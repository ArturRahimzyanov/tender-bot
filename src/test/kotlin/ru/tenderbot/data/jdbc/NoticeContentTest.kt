package ru.tenderbot.data.jdbc

import java.math.BigDecimal
import java.net.URI
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import ru.tenderbot.domain.model.NoticeLot
import ru.tenderbot.domain.model.SubmissionDeadline
import ru.tenderbot.domain.model.TenderDocument
import ru.tenderbot.domain.model.TenderNotice
import ru.tenderbot.domain.model.TenderStatus

class NoticeContentTest {
    private val download = "https://zakupki.gov.ru/223/filestore/public/1.0/download/fz223/file.html"
    private val first = TenderDocument("ТЗ.pdf", URI("$download?uid=00000000-0000-0000-0000-000000000001"))
    private val second = TenderDocument("ТЗ.pdf", URI("$download?uid=00000000-0000-0000-0000-000000000002"))
    private val lot = NoticeLot(title = "Приложение", price = BigDecimal("100000"))
    private val other = lot.copy(price = BigDecimal("150000"))
    private val deadline = SubmissionDeadline(LocalDate.of(2030, 5, 1), LocalTime.of(10, 0))
    private val notice = TenderNotice(
        source = "catalog",
        title = "Разработка",
        primaryPlatform = "eis",
        purchaseNumber = "007",
        version = "1",
        price = BigDecimal("250000"),
        deadline = deadline,
        lots = listOf(lot, other),
        documents = listOf(first, second),
    )

    @Test
    fun orderingWhitespaceAndDecimalScaleDoNotChangeTheHash() {
        val reordered = notice.copy(
            title = " Разработка ",
            purchaseNumber = " 007 ",
            price = BigDecimal("250000.00"),
            lots = listOf(other, lot.copy(price = BigDecimal("100000.0"))),
            documents = listOf(second, first),
        )
        val expected = NoticeContent(notice).hash
        assertEquals(32, expected.size)
        assertContentEquals(expected, NoticeContent(reordered).hash)
    }

    @Test
    fun unknownAndEmptyListsAreDifferent() {
        val empty = notice.copy(lots = emptyList(), documents = emptyList())
        assertChanged(empty, empty.copy(lots = null))
        assertChanged(empty, empty.copy(documents = null))
    }

    @Test
    fun repeatedItemsRemainSignificant() {
        assertChanged(notice, notice.copy(lots = listOf(lot, other, lot)))
        assertChanged(notice, notice.copy(documents = listOf(first, first, second)))
    }

    @Test
    fun eachChangedFieldProducesAnotherHash() {
        assertChanged(notice, notice.copy(version = "2"))
        assertChanged(notice, notice.copy(status = TenderStatus.CANCELLED))
        assertChanged(notice, notice.copy(price = BigDecimal("250000.01")))
        assertChanged(notice, notice.copy(deadline = deadline.copy(zone = ZoneId.of("Europe/Moscow"))))
        assertChanged(notice, notice.copy(deadline = deadline.copy(date = deadline.date.plusDays(1))))
        assertChanged(notice, notice.copy(lots = listOf(lot.copy(price = BigDecimal("99999")), other)))
        assertChanged(notice, notice.copy(documents = listOf(first.copy(name = "Проект.pdf"), second)))
        assertChanged(notice, notice.copy(documents = listOf(second, second)))
        assertChanged(notice, notice.copy(packageComplete = false))
    }

    @Test
    fun onlyPublicLinksContributeToTheHash() {
        val safe = NoticeContent(notice.copy(documents = listOf(first)))
        assertEquals(listOf(first), safe.notice.documents)
        val unsafe = NoticeContent(notice.copy(documents = listOf(first.copy(url = URI("$download?token=demo")))))
        val nameOnly = listOf(first.copy(url = null))
        assertEquals(nameOnly, unsafe.notice.documents)
        assertContentEquals(NoticeContent(notice.copy(documents = nameOnly)).hash, unsafe.hash)
    }

    @Test
    fun hiddenUrlWithoutNameDoesNotMeanNoAttachments() {
        val source = notice.copy(
            primaryUrl = URI("https://example.invalid/notice?regNumber=007"),
            sourceUrl = URI("https://example.invalid/notice?uid=007;token=demo"),
            documents = listOf(TenderDocument(null, URI("$download?token=demo"))),
        )
        val clean = NoticeContent(source).notice
        assertEquals(source.primaryUrl, clean.primaryUrl)
        assertNull(clean.sourceUrl)
        assertNull(clean.documents)
        assertChanged(source, source.copy(documents = emptyList()))
    }

    private fun assertChanged(before: TenderNotice, after: TenderNotice) {
        assertFalse(NoticeContent(before).hash.contentEquals(NoticeContent(after).hash), "Не замечено изменение $after")
    }
}
