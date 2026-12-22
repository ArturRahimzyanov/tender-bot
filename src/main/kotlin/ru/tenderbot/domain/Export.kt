package ru.tenderbot.domain

import java.net.URI

internal data class Export(
    val url: URI,
    val format: String,
    val requiresAuth: Boolean,
)

private val supportedFormats = setOf("json", "xml", "csv", "xlsx")

internal fun selectExport(options: List<Export>, credentialsConfigured: Boolean): Export? {
    val supported = options.filter {
        it.format.lowercase() in supportedFormats &&
            it.url.host != null && it.url.userInfo == null &&
            (it.url.scheme.equals("https", true) || (!it.requiresAuth && it.url.scheme.equals("http", true)))
    }
    return supported.firstOrNull { !it.requiresAuth }
        ?: supported.firstOrNull { credentialsConfigured && it.requiresAuth }
}
