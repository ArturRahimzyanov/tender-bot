package ru.tenderbot.data.source.sprosradar

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import java.math.BigDecimal
import java.time.Duration
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse
import org.springframework.web.client.RestClientException
import ru.tenderbot.app.config.SprosRadarProperties
import ru.tenderbot.data.source.sprosradar.dto.SearchResponseDto
import ru.tenderbot.domain.model.TenderLot
import ru.tenderbot.domain.model.TenderNotice

@Component
internal class SprosRadarClient(
    builder: RestClient.Builder,
    private val settings: SprosRadarProperties,
    private val rateLimiter: SprosRadarRateLimiter = SprosRadarRateLimiter(),
) {
    private val client = builder.baseUrl(settings.baseUrl).build()

    fun search(minPriceRub: BigDecimal, maxPriceRub: BigDecimal): List<TenderLot> =
        searchNotices(minPriceRub, maxPriceRub).flatMap(TenderNotice::toTenderLots)

    fun searchNotices(minPriceRub: BigDecimal, maxPriceRub: BigDecimal): List<TenderNotice> {
        fun read(cursor: String?) = requestPage(minPriceRub, maxPriceRub, cursor, SearchResponseDto::class.java)
        return try {
            collectPages(::read)
        } catch (e: SprosRadarException) {
            if (!e.restartSearch) throw e
            // Только один перезапуск. Коллекции и курсоры старого среза остаются в первом вызове.
            collectPages(::read)
        }
    }

    fun searchRaw(minPriceRub: BigDecimal, maxPriceRub: BigDecimal): String =
        requestPage(minPriceRub, maxPriceRub, null, String::class.java).also {
            if (it.isBlank()) throw SprosRadarException("СпросРадар вернул пустое тело ответа")
        }

    private fun <T : Any> requestPage(min: BigDecimal, max: BigDecimal, cursor: String?, type: Class<T>): T {
        var attempt = 1
        var backoff = Duration.ofSeconds(1)
        while (true) {
            rateLimiter.acquire()
            val failure = try {
                return executeGet(min, max, cursor, type)
            } catch (e: SprosRadarException) {
                e
            } catch (e: RestClientException) {
                e.asSprosRadarFailure()
            }
            if (!failure.retryable) throw failure
            if (attempt >= settings.maxAttempts) throw failure
            // Серверная пауза уже записана в лимитере, в том числе для следующего поиска.
            if (failure.retryAfter == null) rateLimiter.postpone(backoff)
            else if (failure.retryAfter > SprosRadarRateLimiter.MAX_WAIT) throw failure
            attempt++
            backoff = backoff.multipliedBy(2)
        }
    }

    private fun <T : Any> executeGet(min: BigDecimal, max: BigDecimal, cursor: String?, type: Class<T>): T =
        client.get()
            .uri { uri ->
                uri.path("/api/tenders")
                    .queryParam("q", "{query}")
                    .queryParam("law", "223")
                    .queryParam("state", "open")
                    .queryParam("price_min", min.toPlainString())
                    .queryParam("price_max", max.toPlainString())
                    .queryParam("limit", settings.limit)
                if (cursor != null) uri.queryParam("cursor", "{cursor}")
                uri.build(mapOf("query" to settings.query, "cursor" to cursor))
            }
            .accept(MediaType.APPLICATION_JSON)
            .exchange { _, response ->
                val status = response.statusCode
                val headers = response.headers
                if (!status.is2xxSuccessful) {
                    val code = response.errorCode()
                    val retryAfter = rateLimiter.retryAfter(headers.getFirst(HttpHeaders.RETRY_AFTER))
                    val failure = httpFailure(status.value(), code, retryAfter)
                    rateLimiter.observe(headers, failure)
                    throw failure
                }
                rateLimiter.observe(headers)
                if (!MediaType.APPLICATION_JSON.isCompatibleWith(headers.contentType)) {
                    throw SprosRadarException("Ожидался JSON от СпросРадара")
                }
                response.bodyTo(type) ?: throw SprosRadarException("СпросРадар вернул пустое тело ответа")
            }
}

@JsonIgnoreProperties(ignoreUnknown = true)
private data class ErrorResponse(val error: ApiError? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
private data class ApiError(val code: String? = null)

private fun ConvertibleClientHttpResponse.errorCode(): String? = try {
    bodyTo(ErrorResponse::class.java)?.error?.code
} catch (_: RestClientException) {
    // Прокси может вернуть HTML или пустое тело. Решение тогда зависит от HTTP-статуса.
    null
}
