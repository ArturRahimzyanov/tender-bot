package ru.tenderbot.data.source.sprosradar

import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.http.HttpTimeoutException
import java.time.Duration
import org.springframework.web.client.RestClientException

/** В сообщение и цепочку исключений не попадают URL с курсором и тела ответов. */
internal class SprosRadarException(
    message: String,
    val status: Int? = null,
    val code: String? = null,
    val retryable: Boolean = false,
    val retryAfter: Duration? = null,
    val restartSearch: Boolean = false,
) : RuntimeException(message)

internal fun dailyLimitExceeded() =
    SprosRadarException("Суточная квота СпросРадара исчерпана до 00:00 МСК", 429, "daily_quota_exceeded")

internal fun httpFailure(status: Int, code: String?, retryAfter: Duration?): SprosRadarException {
    if (status == 429 && code == "daily_quota_exceeded") return dailyLimitExceeded()
    val reason = when (status) {
        in 300..399 -> "переадресация запрещена"
        400 -> "проверьте параметры запроса"
        401 -> "необходима авторизация"
        403 -> if (code == "pagination_depth_limit") "достигнут предел пагинации" else "доступ запрещён"
        404 -> "ресурс не найден"
        409 -> if (code == "restart_search") "курсор устарел" else "конфликт запроса"
        429 -> "превышена частота запросов или сервис занят"
        in 500..599 -> "ошибка сервера"
        else -> "запрос отклонён"
    }
    val delay = retryAfter ?: when {
        status == 429 -> Duration.ofMinutes(1)
        status == 503 && code == "search_data_preparing" -> Duration.ofSeconds(5)
        else -> null
    }
    val pause = delay?.let { ". Повтор через ${it.seconds} с или позднее" }.orEmpty()
    return SprosRadarException(
        "СпросРадар вернул HTTP $status — $reason$pause",
        status = status,
        code = code,
        retryable = status in setOf(408, 429, 500, 502, 503, 504),
        retryAfter = delay,
        restartSearch = status == 409 && code == "restart_search",
    )
}

internal fun RestClientException.asSprosRadarFailure(): SprosRadarException {
    val temporary = generateSequence<Throwable>(this) { it.cause }.any {
        it is SocketTimeoutException || it is HttpTimeoutException || it is SocketException
    }
    val message = if (temporary) {
        "Временная ошибка соединения со СпросРадаром"
    } else {
        "Не удалось получить или разобрать ответ СпросРадара"
    }
    return SprosRadarException(message, retryable = temporary)
}
