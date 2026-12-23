package ru.tenderbot.data.source.sprosradar

import java.math.BigDecimal
import java.net.URI
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import ru.tenderbot.data.source.sprosradar.dto.CurrentnessDto
import ru.tenderbot.data.source.sprosradar.dto.DocumentDto
import ru.tenderbot.data.source.sprosradar.dto.LotDto
import ru.tenderbot.data.source.sprosradar.dto.SearchResponseDto
import ru.tenderbot.data.source.sprosradar.dto.TenderDto
import ru.tenderbot.domain.model.SubmissionDeadline
import ru.tenderbot.domain.model.TenderDocument
import ru.tenderbot.domain.model.TenderKind
import ru.tenderbot.domain.model.TenderStatus

class SprosRadarMapperTest {
    private val notice = TenderDto(
        purchaseNumber = "00042",
        source = "eis_getDocsIP",
        legalRegime = "223",
        title = "Мобильное приложение",
        price = "420000.50",
        currency = "RUB",
    )

    @Test
    fun snapshotPreservesCollectionPresenceWithoutInventingLotsOrDocuments() {
        val empty = notice.copy(lots = emptyList(), links = emptyList(), packageComplete = false)
        val (unknown, knownEmpty) = SearchResponseDto(listOf(notice, empty)).toTenderNotices()

        assertNull(unknown.lots)
        assertNull(unknown.documents)
        assertNull(unknown.packageComplete)
        assertEquals(emptyList(), knownEmpty.lots)
        assertEquals(emptyList(), knownEmpty.documents)
        assertEquals(false, knownEmpty.packageComplete)
    }

    @Test
    fun missingAndEmptyLotsKeepTheNoticeWithoutInventingALotNumber() {
        val empty = notice.copy(lots = emptyList(), links = emptyList())
        val lots = SearchResponseDto(listOf(notice, empty)).toTenderLots()
        assertEquals(2, lots.size)
        for (lot in lots) {
            assertEquals(TenderKind.FZ_223, lot.kind)
            assertEquals("eis", lot.primaryPlatform)
            assertEquals("00042", lot.purchaseNumber)
            assertEquals(BigDecimal("420000.50"), lot.price)
            assertNull(lot.lotNumber)
            assertNull(lot.key)
        }
        assertNull(lots.first().documents)
        assertEquals(emptyList(), lots.last().documents)
    }

    @Test
    fun eachLotKeepsItsOwnPriceAndSourceIdWithoutAssumingAPrimaryKey() {
        val tender = notice.copy(
            lots = listOf(
                LotDto(id = "001", name = "Android", price = "120000.25", currency = "RUB"),
                LotDto(id = "ios", name = "iOS", price = "2300.00", currency = "EUR"),
                LotDto(),
            ),
            links = listOf(DocumentDto("ТЗ", "https://example.invalid/spec.pdf")),
        )
        val lots = SearchResponseDto(listOf(tender)).toTenderLots()
        assertEquals(listOf("001", "ios", null), lots.map { it.sourceLotId })
        assertEquals(listOf("Android", "iOS", notice.title), lots.map { it.title })
        assertEquals(listOf(BigDecimal("120000.25"), BigDecimal("2300.00"), null), lots.map { it.price })
        assertEquals(listOf("RUB", "EUR", null), lots.map { it.currency?.currencyCode })
        for (lot in lots) {
            assertNull(lot.lotNumber)
            assertNull(lot.key)
            assertEquals(TenderDocument("ТЗ", URI("https://example.invalid/spec.pdf")), lot.documents?.single())
        }
    }

    @Test
    fun statusComesFromEachNotice() {
        val expected = mapOf(
            "open" to TenderStatus.OPEN,
            "expired" to TenderStatus.CLOSED,
            "awarded" to TenderStatus.CLOSED,
            "cancelled" to TenderStatus.CANCELLED,
            "planned" to TenderStatus.UNKNOWN,
            "unrecognized" to TenderStatus.UNKNOWN,
            null to TenderStatus.UNKNOWN,
        )
        val results = expected.keys.map { notice.copy(currentness = CurrentnessDto(it)) }
        assertEquals(expected.values.toList(), SearchResponseDto(results).toTenderLots().map { it.status })
    }

    @Test
    fun onlyAnExplicitOffsetSpecifiesAnInstant() {
        val dates = listOf("2030-05-08", "2030-05-08T10:00:00", "2030-05-08T10:00:00+03:00")
        val results = dates.map { notice.copy(applicationDeadline = it) }
        val (dateOnly, local, offset) = SearchResponseDto(results).toTenderLots().map { it.deadline }
        val date = LocalDate.of(2030, 5, 8)
        assertEquals(SubmissionDeadline(date), dateOnly)
        assertEquals(SubmissionDeadline(date, LocalTime.of(10, 0)), local)
        assertEquals(Instant.parse("2030-05-08T07:00:00Z"), offset?.instant)
    }

    @Test
    fun emptyNoticeIsNotAValidLot() {
        assertFailsWith<IllegalArgumentException> {
            SearchResponseDto(listOf(TenderDto())).toTenderLots()
        }
    }

    @Test
    fun invalidOptionalFieldsDoNotDiscardTheNotice() {
        val partial = notice.copy(
            legalRegime = "other",
            price = "по запросу",
            currency = "unknown",
            applicationDeadline = "2030-02-31T12:00",
            canonicalUrl = "//example.invalid/tender",
            sprosRadarUrl = "https://bad url",
            links = listOf(DocumentDto(), DocumentDto("ТЗ", "file:///tmp/test.pdf")),
        )
        val lot = SearchResponseDto(listOf(partial)).toTenderLots().single()
        assertEquals(TenderKind.UNKNOWN, lot.kind)
        assertNull(lot.price)
        assertNull(lot.currency)
        assertNull(lot.deadline)
        assertNull(lot.primaryUrl)
        assertNull(lot.sourceUrl)
        assertEquals(TenderDocument("ТЗ", null), lot.documents?.single())
    }

    @Test
    fun ordinarySearchDropsPrivateQueryParametersBeforePrintingLinks() {
        val unsafe = notice.copy(
            canonicalUrl = "https://example.invalid/notice?token=demo",
            sprosRadarUrl = "https://example.invalid/card?uid=123;token=demo",
            links = listOf(DocumentDto("ТЗ", "https://example.invalid/spec?uid=123%26token%3Ddemo")),
        )
        val lot = SearchResponseDto(listOf(unsafe)).toTenderLots().single()
        assertNull(lot.primaryUrl)
        assertNull(lot.sourceUrl)
        assertEquals(listOf(TenderDocument("ТЗ", null)), lot.documents)
    }

    @Test
    fun unrecognizableDocumentDoesNotTurnIntoAnExplicitlyEmptyList() {
        val invalid = notice.copy(links = listOf(DocumentDto(null, "file:///tmp/invalid")))
        val lots = SearchResponseDto(listOf(invalid)).toTenderLots()
        assertNull(lots.single().documents)
    }

    @Test
    fun negativePricesAreUnknownForNoticesAndForLots() {
        val invalid = notice.copy(price = "-1", lots = listOf(LotDto(price = "-0.01")))
        val parsed = SearchResponseDto(listOf(invalid)).toTenderNotices().single()
        assertNull(parsed.price)
        assertNull(parsed.lots?.single()?.price)
    }
}
