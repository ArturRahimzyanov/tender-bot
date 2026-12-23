package ru.tenderbot.data.source.sprosradar

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.springframework.http.HttpHeaders

class SprosRadarRateLimiterTest {
    private var now = Instant.parse("2026-12-22T20:00:30Z")
    private val clock = object : Clock() {
        override fun instant() = now
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: ZoneId) = Clock.fixed(now, zone)
    }
    private val limiter = SprosRadarRateLimiter(clock) { now = now.plus(it) }

    @Test
    fun minuteWindowSlidesAcrossClockMinuteBoundaries() {
        val start = now
        limiter.acquire()
        now = start.plusSeconds(20)
        repeat(9) { limiter.acquire() }
        assertEquals(start.plusSeconds(20), now)
        limiter.acquire()
        assertEquals(start.plusSeconds(60), now)
        limiter.acquire()
        assertEquals(start.plusSeconds(80), now)
    }

    @Test
    fun dailyQuotaResetsAtMoscowMidnight() {
        repeat(50) { limiter.acquire() }
        now = Instant.parse("2026-12-22T20:59:59Z")
        assertFailsWith<SprosRadarException> { limiter.acquire() }
        now = now.plusSeconds(1)
        limiter.acquire()
    }

    @Test
    fun responseAfterMidnightUsesTheNewDailyQuota() {
        repeat(50) { limiter.acquire() }
        now = Instant.parse("2026-12-22T21:00:01Z")
        val headers = HttpHeaders().apply {
            set("X-RateLimit-Remaining-Day", "49")
            set("X-RateLimit-Reset-Day", Instant.parse("2026-12-23T21:00:00Z").epochSecond.toString())
        }
        limiter.observe(headers)
        limiter.acquire()
    }

    @Test
    fun serverCanExhaustTheDailyQuotaBeforeTheLocalCounter() {
        val reset = now.plusSeconds(90)
        val headers = HttpHeaders().apply {
            set("X-RateLimit-Remaining-Day", "0")
            set("X-RateLimit-Reset-Day", reset.epochSecond.toString())
        }
        limiter.observe(headers)
        now = reset.minusSeconds(1)
        assertFailsWith<SprosRadarException> { limiter.acquire() }
        now = reset
        limiter.acquire()
    }

    @Test
    fun serverMinuteBalanceAccountsForOtherClientsOnTheSameIp() {
        val start = now
        limiter.acquire()
        limiter.observe(HttpHeaders().apply { set("X-RateLimit-Remaining-Min", "2") })
        repeat(2) { limiter.acquire() }
        assertEquals(start, now)
        limiter.acquire()
        assertEquals(start.plusSeconds(60), now)
    }

    @Test
    fun invalidRetryAfterCannotCancelAnExhaustedMinute() {
        val start = now
        val headers = HttpHeaders().apply {
            set("X-RateLimit-Remaining-Min", "0")
            set("Retry-After", "bad value")
        }
        limiter.observe(headers)
        limiter.acquire()
        assertEquals(start.plusSeconds(60), now)
    }

    @Test
    fun retryAfterAcceptsSecondsAndHttpDate() {
        assertEquals(Duration.ofSeconds(7), limiter.retryAfter(" 7 "))
        assertEquals(Duration.ofDays(2), limiter.retryAfter("172800"))
        assertEquals(Duration.ofSeconds(7), limiter.retryAfter("Tue, 22 Dec 2026 20:00:37 GMT"))
        assertEquals(Duration.ZERO, limiter.retryAfter("Tue, 22 Dec 2026 20:00:29 GMT"))
        assertNull(limiter.retryAfter("-1"))
        assertNull(limiter.retryAfter("not a date"))
    }

    @Test
    fun interruptedWaitPreservesTheInterruptFlag() {
        val interrupted = SprosRadarRateLimiter(clock) { throw InterruptedException() }
        interrupted.postpone(Duration.ofSeconds(1))
        try {
            assertFailsWith<InterruptedException> { interrupted.acquire() }
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }
}
