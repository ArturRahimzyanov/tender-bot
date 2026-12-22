package ru.tenderbot

import java.math.BigDecimal
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.getBean
import org.springframework.boot.runApplication
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import ru.tenderbot.app.config.CollectionProperties

@ExtendWith(OutputCaptureExtension::class)
class TenderBotApplicationTest {
    @Test
    fun loadsDefaultsAndRunsLocalDemo(output: CapturedOutput) {
        runApplication<TenderBotApplication>().use { context ->
            val settings = context.getBean<CollectionProperties>()
            assertEquals(Duration.ofHours(12), settings.interval)
            assertEquals(BigDecimal("100000"), settings.minPriceRub)
            assertEquals(BigDecimal("500000"), settings.maxPriceRub)
            assertContains(output.out, "Выбрана выгрузка CSV без авторизации.")
        }
    }

    @Test
    fun commandLineSettingsReachTheDemo(output: CapturedOutput) {
        runApplication<TenderBotApplication>(
            "--tenderbot.collection.interval=45m",
            "--tenderbot.collection.min-price-rub=125000.50",
        ).use {
            assertContains(output.out, "Бюджет 125000.50–500000 ₽, интервал 45m.")
        }
    }
}
