package ru.tenderbot.data.jdbc

import java.time.Instant
import java.time.ZoneOffset
import kotlin.jvm.optionals.getOrNull
import org.springframework.context.annotation.Profile
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import ru.tenderbot.domain.model.NoticeLot
import ru.tenderbot.domain.model.TenderNotice

internal enum class SnapshotChange { FIRST, CHANGED, UNCHANGED, HISTORICAL, REVIEW, UNRESOLVED }

internal data class SavedSnapshot(
    val snapshotId: Long,
    val tenderId: Long?,
    val inserted: Boolean,
    val change: SnapshotChange,
)

@Repository
@Profile("postgres")
internal class NoticeSnapshotRepository(
    private val jdbc: JdbcClient,
    private val tenders: TenderRepository,
) {
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun save(input: TenderNotice, observedAt: Instant = Instant.now()): SavedSnapshot {
        val content = NoticeContent(input)
        val notice = content.notice
        val tenderId = notice.tenderKey?.let(tenders::upsert)
        // Сериализуем смену текущего снимка. Блокировка совместима с KEY SHARE из upsert.
        if (tenderId != null) {
            jdbc.sql("SELECT id FROM tenders WHERE id = :id FOR NO KEY UPDATE")
                .param("id", tenderId).query(Long::class.javaObjectType).single()
        }

        val insertedId = insertSnapshot(tenderId, content, observedAt)
        val id = insertedId ?: touchSnapshot(checkNotNull(tenderId), content, observedAt)
        if (insertedId != null) {
            notice.lots.orEmpty().forEachIndexed { index, lot -> insertLot(id, index + 1, tenderId, lot) }
            notice.documents.orEmpty().forEachIndexed { index, document ->
                jdbc.sql(
                    """
                    INSERT INTO attachments (snapshot_id, file_no, name, url)
                    VALUES (:snapshot, :file, :name, :url)
                    """.trimIndent(),
                ).param("snapshot", id).param("file", index + 1)
                    .param("name", document.name).param("url", document.url?.toString()).update()
            }
        }

        val change = if (tenderId == null) SnapshotChange.UNRESOLVED else selectCurrent(tenderId, id, notice)
        return SavedSnapshot(id, tenderId, insertedId != null, change)
    }

    private fun insertSnapshot(tenderId: Long?, content: NoticeContent, observedAt: Instant): Long? {
        val notice = content.notice
        return jdbc.sql(
            """
            INSERT INTO notice_snapshots (
                tender_id, source, reported_number, source_version, content_hash, first_seen_at, last_seen_at,
                kind, status, title, primary_url, source_url, price, currency, deadline_date, deadline_time,
                deadline_zone, lots_known, documents_known, package_complete
            ) VALUES (
                :tender, :source, :number, :version, :hash, :seen, :seen,
                :kind, :status, :title, :primaryUrl, :sourceUrl, :price, :currency, :date, :time,
                :zone, :lotsKnown, :documentsKnown, :complete
            )
            ON CONFLICT (tender_id, source, content_hash) DO NOTHING
            RETURNING id
            """.trimIndent(),
        ).params(
            mapOf(
                "tender" to tenderId, "source" to notice.source, "number" to notice.purchaseNumber,
                "version" to notice.version, "hash" to content.hash, "seen" to observedAt.atOffset(ZoneOffset.UTC),
                "kind" to notice.kind.name, "status" to notice.status.name, "title" to notice.title,
                "primaryUrl" to notice.primaryUrl?.toString(), "sourceUrl" to notice.sourceUrl?.toString(),
                "price" to notice.price, "currency" to notice.currency?.currencyCode,
                "date" to notice.deadline?.date, "time" to notice.deadline?.time, "zone" to notice.deadline?.zone?.id,
                "lotsKnown" to (notice.lots != null), "documentsKnown" to (notice.documents != null),
                "complete" to notice.packageComplete,
            ),
        ).query(Long::class.javaObjectType).optional().getOrNull()
    }

    private fun touchSnapshot(tenderId: Long, content: NoticeContent, observedAt: Instant): Long =
        jdbc.sql(
            """
            UPDATE notice_snapshots SET last_seen_at = greatest(last_seen_at, :seen)
            WHERE tender_id = :tender AND source = :source AND content_hash = :hash
            RETURNING id
            """.trimIndent(),
        ).param("seen", observedAt.atOffset(ZoneOffset.UTC)).param("tender", tenderId)
            .param("source", content.notice.source).param("hash", content.hash)
            .query(Long::class.javaObjectType).single()

    private fun insertLot(snapshotId: Long, row: Int, tenderId: Long?, lot: NoticeLot) {
        val number = lot.lotNumber?.takeIf { tenderId != null }
        if (number != null) {
            jdbc.sql(
                """
                INSERT INTO lots (tender_id, lot_number) VALUES (:tender, :number)
                ON CONFLICT (tender_id, lot_number) DO NOTHING
                """.trimIndent(),
            ).param("tender", tenderId).param("number", number).update()
        }
        jdbc.sql(
            """
            INSERT INTO lot_rows (
                snapshot_id, row_no, source_lot_id, reported_lot_number, tender_id, lot_number, title, price, currency
            ) VALUES (:snapshot, :row, :sourceId, :reported, :tender, :number, :title, :price, :currency)
            """.trimIndent(),
        ).params(
            mapOf(
                "snapshot" to snapshotId, "row" to row, "sourceId" to lot.sourceLotId,
                "reported" to lot.reportedLotNumber,
                "tender" to tenderId?.takeIf { number != null }, "number" to number,
                "title" to lot.title, "price" to lot.price, "currency" to lot.currency?.currencyCode,
            ),
        ).update()
    }

    private fun selectCurrent(tenderId: Long, id: Long, notice: TenderNotice): SnapshotChange {
        val previous = jdbc.sql(
            "SELECT id, source, source_version FROM notice_snapshots WHERE tender_id = :tender AND is_current",
        ).param("tender", tenderId).query { rs, _ ->
            CurrentSnapshot(rs.getLong("id"), rs.getString("source"), rs.getString("source_version"))
        }.optional().getOrNull()
        if (previous != null) {
            if (previous.id == id) return SnapshotChange.UNCHANGED
            // Сравниваем только числовые редакции СпросРадара внутри одного источника.
            if (previous.source != notice.source || notice.source != "sprosradar") return SnapshotChange.REVIEW
            val old = previous.version?.toBigIntegerOrNull() ?: return SnapshotChange.REVIEW
            val new = notice.version?.toBigIntegerOrNull() ?: return SnapshotChange.REVIEW
            if (new < old) return SnapshotChange.HISTORICAL
            if (new == old) return SnapshotChange.REVIEW

            jdbc.sql("UPDATE notice_snapshots SET is_current = false WHERE id = :id")
                .param("id", previous.id).update()
        }
        jdbc.sql("UPDATE notice_snapshots SET is_current = true WHERE id = :id").param("id", id).update()
        return if (previous == null) SnapshotChange.FIRST else SnapshotChange.CHANGED
    }

    /** fileNo берём из сохранённого вложения. Повторно полученные байты не создают новую версию. */
    fun recordDocumentVersion(snapshotId: Long, fileNo: Int, bytes: ByteArray): Boolean =
        jdbc.sql(
            """
            INSERT INTO document_versions (snapshot_id, file_no, sha256) VALUES (:snapshot, :file, :hash)
            ON CONFLICT (snapshot_id, file_no, sha256) DO NOTHING
            """.trimIndent(),
        ).param("snapshot", snapshotId).param("file", fileNo).param("hash", sha256(bytes)).update() == 1
}

private data class CurrentSnapshot(val id: Long, val source: String, val version: String?)
