package ru.tenderbot.app.config

import java.net.URI
import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("tenderbot.sprosradar")
internal data class SprosRadarProperties(
    val baseUrl: URI,
    val query: String,
    val limit: Int,
    val maxAttempts: Int = 3,
) {
    init {
        require(
            baseUrl.scheme == "https" && baseUrl.host != null && baseUrl.userInfo == null &&
                baseUrl.query == null && baseUrl.fragment == null
        ) { "Для СпросРадара нужен HTTPS-адрес без логина, параметров и фрагмента" }
        require(query.isNotBlank()) { "Укажи поисковый запрос для СпросРадара" }
        require(limit in 1..20) { "Допустимый размер страницы СпросРадара без ключа — от 1 до 20" }
        require(maxAttempts in 1..5) { "Число попыток на страницу должно быть от 1 до 5" }
    }
}
