package ru.tenderbot.app.config

import java.math.BigDecimal
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertFailsWith

class CollectionPropertiesTest {
    private val settings = CollectionProperties(Duration.ofHours(12), BigDecimal("100000"), BigDecimal("500000"))

    @Test
    fun rejectsNonPositiveInterval() {
        assertFailsWith<IllegalArgumentException> { settings.copy(interval = Duration.ZERO) }
        assertFailsWith<IllegalArgumentException> { settings.copy(interval = Duration.ofHours(-1)) }
    }

    @Test
    fun rejectsNegativeOrInvertedPriceRange() {
        assertFailsWith<IllegalArgumentException> { settings.copy(minPriceRub = BigDecimal("-1")) }
        assertFailsWith<IllegalArgumentException> { settings.copy(maxPriceRub = BigDecimal("99999.99")) }
    }
}
