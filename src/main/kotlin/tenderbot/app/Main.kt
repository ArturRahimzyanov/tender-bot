package tenderbot.app

import java.net.URI
import tenderbot.domain.Export
import tenderbot.domain.selectExport

fun main() {
    val options = listOf(
        Export(URI("https://example.invalid/api"), "JSON", requiresAuth = true),
        Export(URI("https://example.invalid/lots.csv"), "CSV", requiresAuth = false),
    )
    val selected = checkNotNull(selectExport(options, credentialsConfigured = true))
    val access = if (selected.requiresAuth) "с авторизацией" else "без авторизации"
    println("TenderBot · Локальный пример. Выбрана выгрузка ${selected.format} $access.")
}
