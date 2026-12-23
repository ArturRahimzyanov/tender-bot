package ru.tenderbot.data.jdbc

import java.math.BigDecimal
import java.security.MessageDigest
import java.time.temporal.ChronoUnit
import ru.tenderbot.data.withPublicLinks
import ru.tenderbot.domain.model.NoticeLot
import ru.tenderbot.domain.model.TenderNotice
import tools.jackson.databind.json.JsonMapper

/** Для SQL и для хеша используем одни и те же очищенные данные. */
internal class NoticeContent(input: TenderNotice) {
    val notice = input.normalized()
    val hash: ByteArray = sha256(json.writeValueAsBytes(notice.canonicalFields()))
}

internal fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

// Фиксированный формат v1. Настройки Jackson из приложения не должны менять байты хеша.
private val json = JsonMapper()

private fun TenderNotice.canonicalFields() = linkedMapOf(
    "format" to 1,
    "source" to source,
    "platform" to primaryPlatform,
    "number" to purchaseNumber,
    "version" to version,
    "kind" to kind.name,
    "status" to status.name,
    "title" to title,
    "primaryUrl" to primaryUrl?.toString(),
    "sourceUrl" to sourceUrl?.toString(),
    "price" to price?.canonicalAmount(),
    "currency" to currency?.currencyCode,
    "date" to deadline?.date?.toString(),
    "time" to deadline?.time?.toString(),
    "zone" to deadline?.zone?.id,
    "packageComplete" to packageComplete,
    // Сортируем только для сравнения. В БД останется порядок первого наблюдения.
    "lots" to lots?.map { lot ->
        listOf(
            lot.sourceLotId, lot.lotNumber, lot.reportedLotNumber, lot.title,
            lot.price?.canonicalAmount(), lot.currency?.currencyCode,
        )
    }?.sortedBy { json.writeValueAsString(it) },
    "documents" to documents?.map { listOf(it.name, it.url?.toString()) }
        ?.sortedBy { json.writeValueAsString(it) },
)

private fun BigDecimal.canonicalAmount(): String = stripTrailingZeros().toString()

private fun TenderNotice.normalized(): TenderNotice = copy(
    source = source.trim(),
    primaryPlatform = primaryPlatform.clean(),
    purchaseNumber = purchaseNumber.clean(),
    version = version.clean(),
    title = title.trim(),
    deadline = deadline?.copy(time = deadline.time?.truncatedTo(ChronoUnit.MICROS)),
    lots = lots?.map { lot -> lot.normalized() },
).withPublicLinks()

private fun NoticeLot.normalized() = copy(
    sourceLotId = sourceLotId.clean(),
    lotNumber = lotNumber.clean(),
    reportedLotNumber = reportedLotNumber.clean() ?: lotNumber.clean(),
    title = title.clean(),
)

private fun String?.clean() = this?.trim()?.takeIf { it.isNotEmpty() }
