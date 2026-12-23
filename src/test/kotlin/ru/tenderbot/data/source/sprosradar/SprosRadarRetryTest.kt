package ru.tenderbot.data.source.sprosradar

import java.math.BigDecimal
import java.net.SocketTimeoutException
import java.net.URI
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.response.MockRestResponseCreators.withException
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import ru.tenderbot.app.config.SprosRadarProperties

class SprosRadarRetryTest {
    private val waits = mutableListOf<Duration>()
    private var now = Instant.parse("2030-01-01T10:00:00Z")
    private val clock = object : Clock() {
        override fun instant() = now
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: ZoneId) = Clock.fixed(now, zone)
    }
    private val rateLimiter = SprosRadarRateLimiter(clock) {
        waits.add(it)
        now = now.plus(it)
    }
    private val builder = RestClient.builder()
    private val server = MockRestServiceServer.bindTo(builder).build()
    private val settings = SprosRadarProperties(URI.create("https://example.invalid"), "Android", 20)
    private val client = SprosRadarClient(builder, settings, rateLimiter)
    private val emptyPage = """{"results":[], "next_cursor":null}"""
    private val urls = mutableListOf<URI>()

    private fun expect() = server.expect { request ->
        urls.add(request.uri)
        for (header in listOf(HttpHeaders.AUTHORIZATION, HttpHeaders.COOKIE, "X-API-Key")) {
            assertFalse(request.headers.containsHeader(header))
        }
    }

    private fun search() = client.search(BigDecimal("100000"), BigDecimal("500000"))

    @AfterTest
    fun verify() = server.verify()

    @Test
    fun rateLimitRetriesOnlyTheCurrentPageAfterServerDelay() {
        val first = """{"results":[{"purchase_number":"1"}],"next_cursor":"keep+this"}"""
        expect().andRespond(withSuccess(first, MediaType.APPLICATION_JSON))
        expect().andRespond(
            withStatus(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, "7")
                .header("X-RateLimit-Remaining-Min", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .body("""{"error":{"code":"query_limit"}}"""),
        )
        expect().andRespond(withSuccess("""{"results":[{"purchase_number":"2"}]}""", MediaType.APPLICATION_JSON))
        assertEquals(listOf("1", "2"), search().map { it.purchaseNumber })
        assertEquals(urls[1], urls[2])
        assertTrue(urls[1].rawQuery.contains("cursor=keep%2Bthis"))
        assertEquals(listOf(Duration.ofSeconds(7)), waits)
    }

    @Test
    fun timeoutAndBadGatewayUseExponentialBackoff() {
        expect().andRespond(withException(SocketTimeoutException("network details")))
        expect().andRespond(withStatus(HttpStatus.BAD_GATEWAY).contentType(MediaType.TEXT_HTML).body("bad gateway"))
        expect().andRespond(withSuccess(emptyPage, MediaType.APPLICATION_JSON))
        assertTrue(search().isEmpty())
        assertEquals(listOf(Duration.ofSeconds(1), Duration.ofSeconds(2)), waits)
    }

    @Test
    fun retriesAreBoundedAndDoNotExposeServerMessages() {
        repeat(3) {
            expect().andRespond(
                withStatus(HttpStatus.SERVICE_UNAVAILABLE)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("""{"error":{"code":"search_data_preparing","message":"private response"}}"""),
            )
        }
        val failure = assertFailsWith<SprosRadarException> { search() }
        assertEquals(503, failure.status)
        assertFalse(failure.stackTraceToString().contains("private response"))
        assertEquals(listOf(Duration.ofSeconds(5), Duration.ofSeconds(5)), waits)
    }

    @Test
    fun dailyLimitStopsRetriesAndFurtherCalls() {
        expect().andRespond(
            withStatus(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, "86400")
                .contentType(MediaType.APPLICATION_JSON)
                .body("""{"error":{"code":"daily_quota_exceeded"}}"""),
        )
        repeat(2) {
            val failure = assertFailsWith<SprosRadarException> { search() }
            assertEquals("daily_quota_exceeded", failure.code)
        }
        assertTrue(waits.isEmpty())
    }

    @Test
    fun lastPermittedResponseIsReturnedButAnotherPageCannotStart() {
        expect().andRespond(withSuccess(emptyPage, MediaType.APPLICATION_JSON).header("X-RateLimit-Remaining-Day", "0"))
        assertTrue(search().isEmpty())
        assertFailsWith<SprosRadarException> { client.searchRaw(BigDecimal.ZERO, BigDecimal.TEN) }
        assertTrue(waits.isEmpty())
    }

    @Test
    fun rawReturnsFirstPageOnlyAfterTemporaryFailure() {
        val raw = """{"results":[{}],"next_cursor":"ignored"}"""
        expect().andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "8"))
        expect().andRespond(withSuccess(raw, MediaType.APPLICATION_JSON))
        assertEquals(raw, client.searchRaw(BigDecimal.ZERO, BigDecimal.TEN))
        assertEquals(listOf(Duration.ofSeconds(8)), waits)
    }

    @Test
    fun doesNotSleepForHoursOrRetryEarlierThanRequested() {
        expect().andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header(HttpHeaders.RETRY_AFTER, "3600"))
        val error = assertFailsWith<SprosRadarException> { search() }
        assertEquals(429, error.status)
        assertEquals(Duration.ofHours(1), error.retryAfter)
        assertFailsWith<SprosRadarException> { search() }
        assertTrue(waits.isEmpty())
    }

    @Test
    fun lastFailedAttemptStillLimitsTheNextSearch() {
        val single = SprosRadarClient(builder, settings.copy(maxAttempts = 1), rateLimiter)
        expect().andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS))
        expect().andRespond(withSuccess(emptyPage, MediaType.APPLICATION_JSON))
        assertFailsWith<SprosRadarException> { single.search(BigDecimal.ZERO, BigDecimal.TEN) }
        assertTrue(waits.isEmpty())
        assertTrue(search().isEmpty())
        assertEquals(listOf(Duration.ofMinutes(1)), waits)
    }

    @Test
    fun retriesSpendTheSameDailyQuotaAsSuccessfulPages() {
        expect().andRespond(withStatus(HttpStatus.BAD_GATEWAY).header("X-RateLimit-Remaining-Day", "0"))
        val error = assertFailsWith<SprosRadarException> { search() }
        assertEquals("daily_quota_exceeded", error.code)
        assertTrue(waits.isEmpty())
    }

    @Test
    fun terminalHttpErrorsAndInvalidBodiesAreNotRetried() {
        val statuses = listOf(302, 400, 401, 403, 404, 501)
        for (status in statuses) expect().andRespond(withStatus(HttpStatus.valueOf(status)))
        expect().andRespond(withSuccess("not json", MediaType.TEXT_HTML))
        expect().andRespond(withSuccess("""{"error":"private response"}""", MediaType.APPLICATION_JSON))
        expect().andRespond(withSuccess("", MediaType.APPLICATION_JSON))
        for (status in statuses) {
            assertEquals(status, assertFailsWith<SprosRadarException> { search() }.status)
        }
        repeat(3) {
            val failure = assertFailsWith<SprosRadarException> { search() }
            assertFalse(failure.stackTraceToString().contains("private response"))
        }
        assertTrue(waits.isEmpty())
    }
}
