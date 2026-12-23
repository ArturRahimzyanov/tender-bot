package ru.tenderbot.data.source.sprosradar

import ru.tenderbot.data.source.sprosradar.dto.SearchResponseDto
import ru.tenderbot.domain.model.TenderNotice

private const val MAX_NOTICES = 200

internal fun collectPages(readPage: (String?) -> SearchResponseDto): List<TenderNotice> {
    val notices = mutableListOf<TenderNotice>()
    val seen = mutableSetOf<String>()
    var cursor: String? = null
    var version: String? = null
    var exactTotal: Long? = null

    while (true) {
        val page = readPage(cursor)
        if (page.cursorRebased == true || (cursor != null && page.dataVersion != version)) {
            throw SprosRadarException("Сменился срез данных СпросРадара", restartSearch = true)
        }
        version = page.dataVersion
        if (page.totalIsExact == true && page.total != null) {
            if (exactTotal != null && exactTotal != page.total) {
                throw SprosRadarException("СпросРадар изменил число извещений в одном срезе")
            }
            exactTotal = page.total
        }
        if (page.returned != null && page.returned != page.results.size) {
            throw SprosRadarException("Число извещений СпросРадара не совпадает с returned")
        }
        // Лимит сервиса относится к извещениям до разбиения на лоты.
        val noticeCount = notices.size + page.results.size
        if ((exactTotal ?: 0) > MAX_NOTICES || noticeCount > MAX_NOTICES ||
            (noticeCount == MAX_NOTICES && page.nextCursor != null)
        ) {
            throw SprosRadarException("Достигнут предел $MAX_NOTICES извещений. Уточните запрос.")
        }
        try {
            notices += page.toTenderNotices()
        } catch (_: IllegalArgumentException) {
            throw SprosRadarException("В ответе СпросРадара некорректное извещение")
        }
        val next = page.nextCursor
        if (next == null) {
            if (exactTotal != null && notices.size.toLong() != exactTotal) {
                throw SprosRadarException("СпросРадар вернул неполную выдачу")
            }
            return notices
        }
        if (next.isBlank() || !seen.add(next) || page.results.isEmpty()) {
            throw SprosRadarException("СпросРадар вернул некорректное продолжение выдачи")
        }
        cursor = next
    }
}
