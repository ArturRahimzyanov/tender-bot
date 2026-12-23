package ru.tenderbot.domain.model

import java.math.BigDecimal
import java.net.URI
import java.util.Currency

/** Извещение целиком. null у списка означает, что источник не сообщил его состав. */
internal data class TenderNotice(
    val source: String,
    val title: String,
    val kind: TenderKind = TenderKind.UNKNOWN,
    val status: TenderStatus = TenderStatus.UNKNOWN,
    val primaryPlatform: String? = null,
    val purchaseNumber: String? = null,
    val primaryUrl: URI? = null,
    val sourceUrl: URI? = null,
    val price: BigDecimal? = null,
    val currency: Currency? = null,
    val deadline: SubmissionDeadline? = null,
    val version: String? = null,
    val lots: List<NoticeLot>? = null,
    val documents: List<TenderDocument>? = null,
    val packageComplete: Boolean? = null,
) {
    val tenderKey: TenderKey? = TenderKey.from(primaryPlatform, purchaseNumber)

    /** Плоское представление для поиска. Общая цена применима только к извещению целиком. */
    fun toTenderLots(): List<TenderLot> {
        val notice = TenderLot(
            source = source,
            title = title,
            kind = kind,
            status = status,
            primaryPlatform = primaryPlatform,
            purchaseNumber = purchaseNumber,
            primaryUrl = primaryUrl,
            sourceUrl = sourceUrl,
            price = price,
            currency = currency,
            deadline = deadline,
            version = version,
            documents = documents,
        )
        if (lots.isNullOrEmpty()) return listOf(notice)
        return lots.map { lot ->
            notice.copy(
                title = lot.title ?: title,
                sourceLotId = lot.sourceLotId,
                lotNumber = lot.lotNumber,
                price = lot.price,
                currency = lot.currency,
            )
        }
    }
}

internal data class NoticeLot(
    val sourceLotId: String? = null,
    val lotNumber: String? = null,
    val reportedLotNumber: String? = null,
    val title: String? = null,
    val price: BigDecimal? = null,
    val currency: Currency? = null,
)
