package ru.tenderbot.data.source.sprosradar

import java.math.BigDecimal
import java.net.URI
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.TemporalQueries
import java.util.Currency
import ru.tenderbot.data.source.sprosradar.dto.SearchResponseDto
import ru.tenderbot.data.source.sprosradar.dto.TenderDto
import ru.tenderbot.data.withPublicLinks
import ru.tenderbot.domain.model.NoticeLot
import ru.tenderbot.domain.model.SubmissionDeadline
import ru.tenderbot.domain.model.TenderDocument
import ru.tenderbot.domain.model.TenderKind
import ru.tenderbot.domain.model.TenderLot
import ru.tenderbot.domain.model.TenderNotice
import ru.tenderbot.domain.model.TenderStatus

internal fun SearchResponseDto.toTenderNotices(): List<TenderNotice> = results.map { it.toTenderNotice() }

internal fun SearchResponseDto.toTenderLots(): List<TenderLot> = toTenderNotices().flatMap(TenderNotice::toTenderLots)

private fun TenderDto.toTenderNotice(): TenderNotice {
    val notice = TenderNotice(
        source = "sprosradar",
        title = title.clean().orEmpty(),
        kind = if (legalRegime == "223") TenderKind.FZ_223 else TenderKind.UNKNOWN,
        status = when (currentness?.state) {
            "open" -> TenderStatus.OPEN
            "expired", "awarded" -> TenderStatus.CLOSED
            "cancelled" -> TenderStatus.CANCELLED
            else -> TenderStatus.UNKNOWN
        },
        primaryPlatform = if (source?.startsWith("eis_") == true) "eis" else null,
        purchaseNumber = purchaseNumber.clean(),
        primaryUrl = canonicalUrl.toUriOrNull(),
        sourceUrl = sprosRadarUrl.toUriOrNull(),
        price = price.toPrice(),
        currency = currency.toCurrency(),
        deadline = applicationDeadline.clean()?.let(::parseDeadline),
        version = sourceVersion.clean(),
        lots = lots?.map { lot ->
            NoticeLot(
                sourceLotId = lot.id.clean(),
                title = lot.name.clean(),
                price = lot.price.toPrice(),
                currency = lot.currency.toCurrency(),
            )
        },
        documents = links?.map { TenderDocument(it.name, it.url.toUriOrNull()) },
        packageComplete = packageComplete,
    ).withPublicLinks()
    if (lots.isNullOrEmpty()) {
        require(
            notice.title.isNotEmpty() || notice.purchaseNumber != null ||
                notice.primaryUrl != null || notice.sourceUrl != null
        ) { "В извещении СпросРадара нет номера, названия и ссылки" }
    }
    return notice
}

private fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

private fun String?.toPrice(): BigDecimal? = clean()?.toBigDecimalOrNull()?.takeIf { it.signum() >= 0 }

private fun String?.toCurrency(): Currency? = try {
    clean()?.let { Currency.getInstance(it.uppercase()) }
} catch (_: IllegalArgumentException) {
    null
}

private fun String?.toUriOrNull(): URI? = try {
    clean()?.let(URI::create)
} catch (_: IllegalArgumentException) {
    null
}

private fun parseDeadline(value: String): SubmissionDeadline? = try {
    if ('T' !in value) {
        SubmissionDeadline(LocalDate.parse(value))
    } else {
        val parsed = DateTimeFormatter.ISO_DATE_TIME.parse(value)
        SubmissionDeadline(LocalDate.from(parsed), LocalTime.from(parsed), parsed.query(TemporalQueries.zone()))
    }
} catch (_: DateTimeParseException) {
    null
}
