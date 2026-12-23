package ru.tenderbot.app

import java.net.URI
import kotlin.time.toKotlinDuration
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import ru.tenderbot.app.config.CollectionProperties
import ru.tenderbot.data.jdbc.NoticeSnapshotRepository
import ru.tenderbot.data.source.sprosradar.SprosRadarClient
import ru.tenderbot.domain.Export
import ru.tenderbot.domain.model.TenderLot
import ru.tenderbot.domain.model.TenderStatus
import ru.tenderbot.domain.selectExport

@Component
@Profile("!db-check")
internal class ExportDemo(
    private val settings: CollectionProperties,
    private val sprosRadar: SprosRadarClient,
    private val snapshots: NoticeSnapshotRepository? = null,
) : ApplicationRunner {
    override fun run(args: ApplicationArguments) {
        if ("--save" in args.sourceArgs) {
            require("--sprosradar" in args.sourceArgs && "--raw" !in args.sourceArgs) {
                "Сохранение доступно с --sprosradar без --raw"
            }
            val repository = requireNotNull(snapshots) { "Для --save включите профиль postgres" }
            // Сначала проверяем выдачу целиком, затем открываем транзакцию на каждое извещение.
            val notices = sprosRadar.searchNotices(settings.minPriceRub, settings.maxPriceRub)
            val saved = notices.map { repository.save(it) }
            println("СпросРадар · извещений ${saved.size} · новых снимков ${saved.count { it.inserted }}")
            saved.groupingBy { it.change }.eachCount().forEach { (change, count) -> println("$change · $count") }
            return
        }
        if ("--sprosradar" in args.sourceArgs) {
            if ("--raw" in args.sourceArgs) {
                println(sprosRadar.searchRaw(settings.minPriceRub, settings.maxPriceRub))
            } else {
                val lots = sprosRadar.search(settings.minPriceRub, settings.maxPriceRub)
                println("СпросРадар · всего записей после разбора лотов — ${lots.size}")
                lots.forEach(::printLot)
            }
            return
        }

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

private fun printLot(lot: TenderLot) {
    val status = when (lot.status) {
        TenderStatus.OPEN -> "приём заявок по данным источника"
        TenderStatus.CLOSED -> "приём завершён"
        TenderStatus.CANCELLED -> "отменена"
        TenderStatus.UNKNOWN -> "статус неизвестен"
    }
    val price = lot.price?.let { "$it ${lot.currency ?: "валюта неизвестна"}" }
    val deadline = lot.deadline?.run {
        listOfNotNull(date, time, zone ?: "(часовой пояс неизвестен)").joinToString(" ")
    }
    val lotLabel = lot.lotNumber?.let { "лот № $it" } ?: "номер лота неизвестен"
    println()
    println(lot.title.ifBlank { "Без названия" })
    println("Закупка ${lot.purchaseNumber ?: "без номера"} · $lotLabel · $status")
    println("Цена ${price ?: "неизвестна"} · срок подачи ${deadline ?: "неизвестен"}")
    println("Вложений по данным источника — ${lot.documents?.size ?: "неизвестно"} · допуск требует проверки")
    (lot.primaryUrl ?: lot.sourceUrl)?.let(::println)
}
