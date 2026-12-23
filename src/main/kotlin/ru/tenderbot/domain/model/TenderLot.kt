package ru.tenderbot.domain.model

import java.math.BigDecimal
import java.net.URI
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Currency

internal enum class TenderKind { FZ_223, COMMERCIAL, UNKNOWN }

internal enum class TenderStatus { OPEN, CLOSED, CANCELLED, UNKNOWN }

internal data class LotKey(
    val primaryPlatform: String,
    val purchaseNumber: String,
    val lotNumber: String,
)

/** Номера закупки и лота берём из первоисточника. У агрегатора может быть собственная нумерация. */
internal data class TenderLot(
    val source: String,
    val title: String,
    val kind: TenderKind = TenderKind.UNKNOWN,
    val status: TenderStatus = TenderStatus.UNKNOWN,
    val primaryPlatform: String? = null,
    val purchaseNumber: String? = null,
    val lotNumber: String? = null,
    // Внутренний идентификатор лота у источника не входит в ключ первичной площадки.
    val sourceLotId: String? = null,
    val primaryUrl: URI? = null,
    val sourceUrl: URI? = null,
    val price: BigDecimal? = null,
    val currency: Currency? = null,
    val deadline: SubmissionDeadline? = null,
    val version: String? = null,
    // null — источник не сообщил состав документов, пустой список — вложений нет.
    val documents: List<TenderDocument>? = null,
) {
    val tenderKey: TenderKey? = TenderKey.from(primaryPlatform, purchaseNumber)
    val key: LotKey? = if (tenderKey != null && !lotNumber.isNullOrBlank()) {
        LotKey(tenderKey.primaryPlatform, tenderKey.purchaseNumber, lotNumber.trim())
    } else {
        null
    }
}

internal data class TenderDocument(val name: String?, val url: URI?)

internal data class SubmissionDeadline(
    val date: LocalDate,
    val time: LocalTime? = null,
    val zone: ZoneId? = null,
) {
    /** Точный момент известен, только если местному времени соответствует одно смещение. */
    val instant: Instant?
        get() {
            val local = date.atTime(time ?: return null)
            val offset = zone?.rules?.getValidOffsets(local)?.singleOrNull() ?: return null
            return local.toInstant(offset)
        }
}
