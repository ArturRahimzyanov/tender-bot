package ru.tenderbot.data.source.sprosradar

import java.math.BigDecimal
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.springframework.beans.factory.getBean
import org.springframework.boot.runApplication
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.anything
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import ru.tenderbot.TenderBotApplication
import ru.tenderbot.app.config.SprosRadarProperties
import ru.tenderbot.domain.model.TenderStatus

class SprosRadarClientTest {
    @Test
    fun springConvertsOneNoticeIntoTwoLotsAndKeepsRawModeAvailable() {
        val json = """
            {
              "results": [{
                "purchase_number": "00042", "source_version": 2, "legal_regime": "223",
                "source": "eis_getDocsIP", "currentness": {"state": "open"},
                "canonical_url": "https://example.invalid/notice/42",
                "sprosradar_url": "https://example.invalid/catalog/42",
                "application_deadline": "2030-05-08T10:00:00",
                "lots": [
                  {"name": "Android", "price": "120000.50", "currency": "RUB"},
                  {"name": "iOS", "price": null}
                ],
                "package_complete": false
              }]
            }
        """.trimIndent()

        runApplication<TenderBotApplication>().use { context ->
            val builder = context.getBean<RestClient.Builder>()
            val server = MockRestServiceServer.bindTo(builder).build()
            repeat(2) { server.expect(anything()).andRespond(withSuccess(json, MediaType.APPLICATION_JSON)) }
            val client = SprosRadarClient(builder, context.getBean<SprosRadarProperties>())
            val min = BigDecimal("100000")
            val max = BigDecimal("500000")

            val lots = client.search(min, max)
            assertEquals(listOf("Android", "iOS"), lots.map { it.title })
            assertEquals(listOf(BigDecimal("120000.50"), null), lots.map { it.price })
            for (lot in lots) {
                assertEquals("00042", lot.purchaseNumber)
                assertEquals("2", lot.version)
                assertEquals(TenderStatus.OPEN, lot.status)
                assertEquals(URI("https://example.invalid/notice/42"), lot.primaryUrl)
                assertEquals(URI("https://example.invalid/catalog/42"), lot.sourceUrl)
                assertNull(lot.deadline?.instant)
                assertNull(lot.key)
            }
            assertEquals(json, client.searchRaw(min, max))
            server.verify()
        }
    }
}
