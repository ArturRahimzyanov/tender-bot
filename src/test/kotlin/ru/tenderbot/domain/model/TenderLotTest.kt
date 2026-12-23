package ru.tenderbot.domain.model

import java.math.BigDecimal
import java.net.URI
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Currency
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TenderLotTest {
    private val lot = TenderLot(
        source = "catalog",
        title = "Разработка приложения",
        kind = TenderKind.FZ_223,
        primaryPlatform = "eis",
        purchaseNumber = "00042",
        lotNumber = "1",
    )

    @Test
    fun sourceAndRevisionDoNotAffectLotIdentity() {
        val revision = lot.copy(
            source = "registry",
            version = "2",
            price = BigDecimal("125000.75"),
            documents = listOf(TenderDocument("ТЗ", URI("https://example.invalid/spec.pdf"))),
        )
        assertEquals(LotKey("eis", "00042", "1"), lot.key)
        assertEquals(lot.key, revision.key)
    }

    @Test
    fun tenderIdentitySurvivesDifferentSourcesRevisionsAndMissingLotNumbers() {
        val key = assertNotNull(lot.tenderKey)
        val otherSource = lot.copy(source = "another", version = "2", lotNumber = null, sourceLotId = "42")
        assertNull(otherSource.key)
        assertEquals(key, otherSource.tenderKey)
        assertEquals(key, lot.copy(lotNumber = "2").tenderKey)
        assertEquals(key, TenderKey.from(" eis ", " 00042\t"))
        assertNotEquals(key, TenderKey.from("eis", "42"))
        assertNotEquals(key, TenderKey.from("other", "00042"))
    }

    @Test
    fun incompleteTenderIdentityCannotBeUsedForUpsert() {
        assertNull(lot.copy(primaryPlatform = null).tenderKey)
        assertNull(lot.copy(primaryPlatform = " ").tenderKey)
        assertNull(lot.copy(primaryPlatform = "a b").tenderKey)
        assertNull(lot.copy(purchaseNumber = null).tenderKey)
        assertNull(lot.copy(purchaseNumber = "\t ").tenderKey)
    }

    @Test
    fun everyPartOfThePrimaryKeyMatters() {
        assertNotEquals(lot.key, lot.copy(primaryPlatform = "other").key)
        assertNotEquals(lot.key, lot.copy(purchaseNumber = "00043").key)
        assertNotEquals(lot.key, lot.copy(lotNumber = "2").key)
        assertEquals(lot.key, lot.copy(lotNumber = " 1 ").key)
    }

    @Test
    fun incompleteIdentifiersCannotProduceADeduplicationKey() {
        assertNull(lot.copy(lotNumber = null).key)
        assertNull(lot.copy(lotNumber = " ").key)
        assertNull(lot.copy(purchaseNumber = null).key)
        assertNull(lot.copy(primaryPlatform = null).key)
    }

    @Test
    fun undisclosedPriceAndDocumentsRemainUnknown() {
        val partial = TenderLot(
            source = "marketplace",
            title = "Поддержка iOS",
            currency = Currency.getInstance("RUB"),
        )
        assertNull(partial.price)
        assertNull(partial.documents)
        assertEquals(TenderKind.UNKNOWN, partial.kind)
        assertEquals(TenderStatus.UNKNOWN, partial.status)
    }

    @Test
    fun deadlineDoesNotAssumeMidnightOrTheJvmTimeZone() {
        val dateOnly = SubmissionDeadline(LocalDate.of(2030, 5, 8))
        val local = dateOnly.copy(time = LocalTime.of(10, 0))
        assertNull(dateOnly.copy(zone = ZoneOffset.UTC).instant)
        assertNull(local.instant)
        assertEquals(Instant.parse("2030-05-08T07:00:00Z"), local.copy(zone = ZoneOffset.ofHours(3)).instant)
    }

    @Test
    fun skippedOrRepeatedLocalTimeHasNoUniqueInstant() {
        val zone = ZoneId.of("Europe/Berlin")
        val clockTime = LocalTime.of(2, 30)
        assertNull(SubmissionDeadline(LocalDate.of(2025, 3, 30), clockTime, zone).instant)
        assertNull(SubmissionDeadline(LocalDate.of(2025, 10, 26), clockTime, zone).instant)
    }
}
