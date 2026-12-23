package ru.tenderbot.data.source.sprosradar

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import org.springframework.http.HttpHeaders

/** Квота песочницы общая для страниц, повторов и режима --raw в этом процессе. */
internal class SprosRadarRateLimiter(
    private val clock: Clock = Clock.systemUTC(),
    private val sleep: (Duration) -> Unit = Thread::sleep,
) {
    private val minute = ArrayDeque<Instant>()
    private var remainingToday = PER_DAY
    private var resetAt = nextMidnight(clock.instant())
    private var blockedUntil = Instant.MIN

    fun acquire() {
        while (true) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val wait = synchronized(this) { reserve(clock.instant()) } ?: return
            if (wait > MAX_WAIT) {
                throw SprosRadarException("СпросРадар просит подождать дольше минуты. Повторите поиск позже.")
            }
            try {
                sleep(wait)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw e
            }
        }
    }

    private fun resetDayIfNeeded(now: Instant) {
        if (now >= resetAt) {
            remainingToday = PER_DAY
            resetAt = nextMidnight(now)
        }
    }

    private fun reserve(now: Instant): Duration? {
        resetDayIfNeeded(now)
        if (remainingToday == 0) throw dailyLimitExceeded()
        while (minute.isNotEmpty() && minute.first() <= now.minus(WINDOW)) minute.removeFirst()
        val next = if (minute.size >= PER_MINUTE) maxOf(blockedUntil, minute.first().plus(WINDOW)) else blockedUntil
        if (now < next) return Duration.between(now, next)
        minute.addLast(now)
        remainingToday--
        return null
    }

    @Synchronized
    fun observe(headers: HttpHeaders, failure: SprosRadarException? = null) {
        val now = clock.instant()
        // Запрос мог начаться вчера, а заголовки уже относятся к новым суткам.
        resetDayIfNeeded(now)
        headers.getFirst("X-RateLimit-Reset-Day")?.toLongOrNull()
            ?.takeIf { it in (now.epochSecond + 1)..(now.epochSecond + 86_400) }
            ?.let { resetAt = Instant.ofEpochSecond(it) }
        headers.getFirst("X-RateLimit-Remaining-Day")?.toIntOrNull()
            ?.takeIf { it >= 0 }?.let { remainingToday = minOf(remainingToday, it) }
        if (failure?.status == 429 && failure.code == "daily_quota_exceeded") remainingToday = 0
        if (failure?.retryable == true) failure.retryAfter?.let(::postpone)

        // Остальные потребители с того же IP могли потратить часть минутной квоты.
        val left = headers.getFirst("X-RateLimit-Remaining-Min")?.toIntOrNull()
        if (left == null || left !in 0..PER_MINUTE) return
        if (left == 0 && failure?.status == 429 && failure.retryAfter != null) return
        while (minute.size < PER_MINUTE - left) minute.addLast(now)
    }

    @Synchronized
    fun postpone(delay: Duration) {
        val now = clock.instant()
        val until = if (delay >= Duration.between(now, Instant.MAX)) Instant.MAX else now.plus(delay)
        blockedUntil = maxOf(blockedUntil, until)
    }

    fun retryAfter(value: String?): Duration? {
        val text = value?.trim() ?: return null
        if (text.isNotEmpty() && text.all { it in '0'..'9' }) {
            return Duration.ofSeconds(text.toLongOrNull() ?: Long.MAX_VALUE)
        }
        return try {
            val date = ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME)
            Duration.between(clock.instant(), date.toInstant()).coerceAtLeast(Duration.ZERO)
        } catch (_: DateTimeParseException) {
            null
        }
    }

    private fun nextMidnight(now: Instant): Instant =
        now.atZone(MOSCOW).toLocalDate().plusDays(1).atStartOfDay(MOSCOW).toInstant()

    companion object {
        val MAX_WAIT: Duration = Duration.ofMinutes(1)
        private val WINDOW = Duration.ofMinutes(1)
        private val MOSCOW: ZoneId = ZoneId.of("Europe/Moscow")
        private const val PER_MINUTE = 10
        private const val PER_DAY = 50
    }
}
