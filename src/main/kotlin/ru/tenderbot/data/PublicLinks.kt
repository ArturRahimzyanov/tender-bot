package ru.tenderbot.data

import java.net.URI
import ru.tenderbot.domain.model.TenderDocument
import ru.tenderbot.domain.model.TenderNotice

// Идентификаторы карточек и файлов. Проверяем параметр целиком, включая значение.
private val publicParameter = Regex(
    """(?:regNumber|uid|id|fileId|noticeInfoId|purchaseId)=[A-Za-z0-9._~-]+""",
    RegexOption.IGNORE_CASE,
)

private fun URI?.publicLink(): URI? {
    if (this == null || host == null || userInfo != null || fragment != null) return null
    if (!scheme.equals("https", true) && !scheme.equals("http", true)) return null
    if (rawQuery?.split('&')?.any { !publicParameter.matches(it) } == true) return null
    return this
}

/** Обычный вывод и хранилище используют одинаковые правила отбора ссылок. */
internal fun TenderNotice.withPublicLinks(): TenderNotice = copy(
    primaryUrl = primaryUrl.publicLink(),
    sourceUrl = sourceUrl.publicLink(),
    documents = documents?.let { supplied ->
        if (supplied.isEmpty()) return@let emptyList()
        supplied.mapNotNull { document ->
            val name = document.name?.trim()?.takeIf { it.isNotEmpty() }
            val url = document.url.publicLink()
            if (name == null && url == null) null else TenderDocument(name, url)
        }.ifEmpty { null } // Потеря всех ссылок не подтверждает отсутствие вложений.
    },
)
