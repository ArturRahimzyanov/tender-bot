package ru.tenderbot.domain

import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExportTest {
    private val api = Export(URI("https://example.invalid/api"), "JSON", requiresAuth = true)
    private val publicFeed = Export(URI("https://example.invalid/lots"), "csv", requiresAuth = false)

    @Test
    fun publicFeedWinsEvenWhenApiComesFirstAndHasCredentials() {
        assertEquals(publicFeed, selectExport(listOf(api, publicFeed), credentialsConfigured = true))
    }

    @Test
    fun restrictedApiIsAvailableOnlyWithCredentials() {
        assertNull(selectExport(listOf(api), credentialsConfigured = false))
        assertEquals(api, selectExport(listOf(api), credentialsConfigured = true))
    }

    @Test
    fun htmlAndEmailAreNotDataSources() {
        val page = publicFeed.copy(format = "HTML")
        val email = publicFeed.copy(url = URI("mailto:tenders@example.invalid"))
        assertNull(selectExport(listOf(page, email), credentialsConfigured = true))
    }

    @Test
    fun privateFeedCannotSendCredentialsOverPlainHttp() {
        val insecure = api.copy(url = URI("http://example.invalid/api"))
        assertNull(selectExport(listOf(insecure), credentialsConfigured = true))
    }
}
