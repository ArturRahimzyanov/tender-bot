package ru.tenderbot.app

import java.net.URI
import kotlin.time.toKotlinDuration
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.stereotype.Component
import ru.tenderbot.app.config.CollectionProperties
import ru.tenderbot.domain.Export
import ru.tenderbot.domain.selectExport

@Component
internal class ExportDemo(private val settings: CollectionProperties) : ApplicationRunner {
    override fun run(args: ApplicationArguments) {
        val options = listOf(
            Export(URI("https://example.invalid/api"), "JSON", requiresAuth = true),
            Export(URI("https://example.invalid/lots.csv"), "CSV", requiresAuth = false),
        )
        val selected = checkNotNull(selectExport(options, credentialsConfigured = true))
        val access = if (selected.requiresAuth) "с авторизацией" else "без авторизации"
        println("TenderBot · Локальный пример. Выбрана выгрузка ${selected.format} $access.")
        println("Бюджет ${settings.minPriceRub}–${settings.maxPriceRub} ₽, интервал ${settings.interval.toKotlinDuration()}.")
    }
}
