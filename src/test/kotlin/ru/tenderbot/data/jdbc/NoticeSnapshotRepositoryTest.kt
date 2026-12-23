package ru.tenderbot.data.jdbc

import java.math.BigDecimal
import java.net.URI
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.Currency
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Tag
import org.springframework.beans.factory.getBean
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import ru.tenderbot.domain.model.NoticeLot
import ru.tenderbot.domain.model.SubmissionDeadline
import ru.tenderbot.domain.model.TenderDocument
import ru.tenderbot.domain.model.TenderNotice

@Tag("jdbc")
class NoticeSnapshotRepositoryTest {
    private val notice = TenderNotice(
        source = "sprosradar",
        title = "Android",
        primaryPlatform = "eis",
        purchaseNumber = "007",
        version = "1",
        price = BigDecimal("100000"),
        currency = Currency.getInstance("RUB"),
    )

    @Test
    fun storedHashIsStableButADifferentPriceEvenWithinOneRevisionIsRecorded() = withPostgres { context ->
        val repository = context.getBean<NoticeSnapshotRepository>()
        val jdbc = context.getBean<JdbcClient>()
        val time = Instant.parse("2030-01-01T10:00:00Z")
        val first = repository.save(notice, time)
        val repeated = repository.save(notice.copy(price = BigDecimal("100000.00")), time.plusSeconds(60))
        repository.save(notice, time.plusSeconds(10))
        val different = repository.save(notice.copy(price = BigDecimal("100001")), time.plusSeconds(90))

        assertEquals(SnapshotChange.FIRST, first.change)
        assertEquals(first.snapshotId, repeated.snapshotId)
        assertFalse(repeated.inserted)
        assertEquals(SnapshotChange.UNCHANGED, repeated.change)
        assertTrue(different.inserted)
        assertNotEquals(first.snapshotId, different.snapshotId)
        assertEquals(SnapshotChange.REVIEW, different.change)
        assertEquals(first.snapshotId, jdbc.currentId())
        val age = jdbc.long(
            "SELECT extract(epoch FROM last_seen_at - first_seen_at)::bigint FROM notice_snapshots WHERE is_current",
        )
        assertEquals(60L, age)
        val hashes = jdbc.sql("SELECT encode(content_hash, 'hex') FROM notice_snapshots ORDER BY id")
            .query(String::class.java).list()
        // Контрольные значения формата v1. Изменение сериализации потребует явного решения о совместимости.
        assertEquals(
            listOf(
                "e688c4ca8ca4ef809ed605b717485aaac26c6cf5c4fbfbccfbf9b063b7013217",
                "9ddc5dd37854c465365d3d1eff3913365530d4b4212165b4b4db0411c89f3f52",
            ),
            hashes,
        )
        println("Цена 100000 и 100000.00 · ${hashes.first()} · один снимок")
        println("Цена 100001 · ${hashes.last()} · новый снимок той же редакции")
    }

    @Test
    fun repeatPreservesLotAndDocumentPositionsAndDownloadedVersions() = withPostgres { context ->
        val repository = context.getBean<NoticeSnapshotRepository>()
        val jdbc = context.getBean<JdbcClient>()
        val lots = listOf(NoticeLot(lotNumber = "01"), NoticeLot(sourceLotId = "xy"))
        val docs = listOf(TenderDocument("ТЗ", null), TenderDocument(null, URI("https://example.invalid/terms")))
        val deadline = SubmissionDeadline(LocalDate.of(2030, 5, 1), LocalTime.of(10, 15))
        val full = notice.copy(lots = lots, documents = docs, deadline = deadline)
        val first = repository.save(full)
        val bytes = "Первая редакция".toByteArray()
        assertTrue(repository.recordDocumentVersion(first.snapshotId, 1, bytes))
        val repeated = repository.save(full.copy(lots = lots.reversed(), documents = docs.reversed()))
        assertEquals(first.snapshotId, repeated.snapshotId)
        assertFalse(repository.recordDocumentVersion(first.snapshotId, 1, bytes))
        assertTrue(repository.recordDocumentVersion(first.snapshotId, 1, "Другая редакция".toByteArray()))
        assertEquals(2L, jdbc.long("SELECT count(*) FROM document_versions"))
        assertEquals("ТЗ", jdbc.sql("SELECT name FROM attachments WHERE file_no = 1").query(String::class.java).single())
        assertEquals(1L, jdbc.long("SELECT count(*) FROM lot_rows WHERE row_no = 1 AND lot_number = '01'"))
        assertEquals(
            1L,
            jdbc.long("SELECT count(*) FROM lot_rows WHERE row_no = 2 AND tender_id IS NULL AND lot_number IS NULL"),
        )
        assertEquals(2L, jdbc.long("SELECT count(*) FROM lot_rows WHERE price IS NULL"))
        assertEquals(
            1L,
            jdbc.long("SELECT count(*) FROM notice_snapshots WHERE deadline_time = '10:15' AND deadline_zone IS NULL"),
        )

        val newer = repository.save(full.copy(version = "10", deadline = deadline.copy(date = deadline.date.plusDays(1))))
        assertEquals(SnapshotChange.CHANGED, newer.change)
        assertEquals(1L, jdbc.long("SELECT count(*) FROM lots"))
        assertEquals(4L, jdbc.long("SELECT count(*) FROM lot_rows"))
        assertEquals(4L, jdbc.long("SELECT count(*) FROM attachments"))
        assertEquals(SnapshotChange.HISTORICAL, repository.save(full.copy(version = "2")).change)
        assertEquals(SnapshotChange.HISTORICAL, repository.save(full).change)
        assertEquals(SnapshotChange.REVIEW, repository.save(full.copy(source = "another", version = "11")).change)
        assertEquals(newer.snapshotId, jdbc.currentId())
    }

    @Test
    fun missingIdentityAndMissingListsDoNotCreateFictitiousLots() = withPostgres { context ->
        val repository = context.getBean<NoticeSnapshotRepository>()
        val jdbc = context.getBean<JdbcClient>()
        val partial = notice.copy(primaryPlatform = null, lots = listOf(NoticeLot(lotNumber = "5")))
        val unresolved = repository.save(partial)
        assertNull(unresolved.tenderId)
        assertEquals(SnapshotChange.UNRESOLVED, unresolved.change)
        assertNotEquals(unresolved.snapshotId, repository.save(partial).snapshotId)
        assertEquals(0L, jdbc.long("SELECT count(*) FROM tenders"))
        assertEquals(0L, jdbc.long("SELECT count(*) FROM notice_snapshots WHERE is_current"))
        assertEquals(0L, jdbc.long("SELECT count(*) FROM lots"))
        assertEquals(2L, jdbc.long("SELECT count(*) FROM lot_rows WHERE reported_lot_number = '5' AND lot_number IS NULL"))

        val hidden = TenderDocument(null, URI("https://example.invalid/spec?token=demo"))
        repository.save(notice.copy(documents = listOf(hidden)))
        repository.save(notice.copy(version = "2", lots = emptyList(), documents = emptyList()))
        assertEquals(1L, jdbc.long("SELECT count(*) FROM notice_snapshots WHERE NOT documents_known AND NOT lots_known"))
        assertEquals(
            1L,
            jdbc.long("SELECT count(*) FROM notice_snapshots WHERE is_current AND documents_known AND lots_known"),
        )
        assertEquals(2L, jdbc.long("SELECT count(*) FROM lot_rows"))
        assertEquals(0L, jdbc.long("SELECT count(*) FROM attachments"))
    }

    @Test
    fun aDuplicateConfirmedLotRollsBackTheWholeNotice() = withPostgres { context ->
        val repository = context.getBean<NoticeSnapshotRepository>()
        val jdbc = context.getBean<JdbcClient>()
        val lot = NoticeLot(lotNumber = "1")
        assertFailsWith<DuplicateKeyException> { repository.save(notice.copy(lots = listOf(lot, lot))) }
        for (table in listOf("tenders", "notice_snapshots", "lots", "lot_rows")) {
            assertEquals(0L, jdbc.long("SELECT count(*) FROM $table"))
        }
    }

    @Test
    fun concurrentWritersOnExistingTenderCreateOneSnapshotAndOneSetOfChildren() = withPostgres { context ->
        val repository = context.getBean<NoticeSnapshotRepository>()
        val jdbc = context.getBean<JdbcClient>()
        val previous = repository.save(notice)
        val next = notice.copy(
            version = "2",
            lots = listOf(NoticeLot(lotNumber = "1")),
            documents = listOf(TenderDocument("ТЗ", null)),
        )
        val start = CyclicBarrier(2)
        Executors.newFixedThreadPool(2).use { pool ->
            val saves = List(2) {
                pool.submit<SavedSnapshot> {
                    start.await(5, TimeUnit.SECONDS)
                    repository.save(next)
                }
            }.map { it.get(10, TimeUnit.SECONDS) }
            assertEquals(1, saves.count { it.inserted })
            assertEquals(setOf(SnapshotChange.CHANGED, SnapshotChange.UNCHANGED), saves.map { it.change }.toSet())
            assertEquals(setOf(jdbc.currentId()), saves.map { it.snapshotId }.toSet())
            assertNotEquals(previous.snapshotId, jdbc.currentId())
        }
        assertEquals(2L, jdbc.long("SELECT count(*) FROM notice_snapshots"))
        assertEquals(1L, jdbc.long("SELECT count(*) FROM lot_rows"))
        assertEquals(1L, jdbc.long("SELECT count(*) FROM attachments"))
    }

    private fun JdbcClient.long(sql: String) = sql(sql).query(Long::class.javaObjectType).single()
    private fun JdbcClient.currentId() = long("SELECT id FROM notice_snapshots WHERE is_current")
}
