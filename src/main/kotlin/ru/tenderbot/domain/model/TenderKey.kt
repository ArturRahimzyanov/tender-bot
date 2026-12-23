package ru.tenderbot.domain.model

/** Номер на первичной площадке сохраняем как текст, включая ведущие нули. */
@ConsistentCopyVisibility
internal data class TenderKey private constructor(
    val primaryPlatform: String,
    val purchaseNumber: String,
) {
    companion object {
        fun from(primaryPlatform: String?, purchaseNumber: String?): TenderKey? {
            val platform = primaryPlatform?.trim()
            val number = purchaseNumber?.trim()
            if (platform.isNullOrEmpty() || platform.any(Char::isWhitespace) || number.isNullOrEmpty()) return null
            return TenderKey(platform, number)
        }
    }
}
