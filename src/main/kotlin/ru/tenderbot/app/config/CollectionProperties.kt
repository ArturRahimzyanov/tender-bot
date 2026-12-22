package ru.tenderbot.app.config

import java.math.BigDecimal
import java.time.Duration
import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("tenderbot.collection")
internal data class CollectionProperties(
    val interval: Duration,
    val minPriceRub: BigDecimal,
    val maxPriceRub: BigDecimal,
) {
    init {
        require(interval > Duration.ZERO) { "Интервал сбора должен быть положительным" }
        require(minPriceRub >= BigDecimal.ZERO) { "Минимальная цена не может быть отрицательной" }
        require(maxPriceRub >= minPriceRub) { "Максимальная цена не может быть меньше минимальной" }
    }
}
