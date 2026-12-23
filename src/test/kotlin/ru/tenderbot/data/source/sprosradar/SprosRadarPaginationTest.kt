package ru.tenderbot.data.source.sprosradar

import java.math.BigDecimal
import java.net.URI
import java.net.URLDecoder
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.ResponseCreator
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import ru.tenderbot.app.config.SprosRadarProperties

class SprosRadarPaginationTest {
    private val query = "Приложение A+B & iOS"
    private val builder = RestClient.builder()
    private val server = MockRestServiceServer.bindTo(builder).build()
    private val client = SprosRadarClient(builder, SprosRadarProperties(URI.create("https://example.invalid"), query, 3))

    @AfterTest
    fun verifyRequests() = server.verify()

    @Test
    fun followsOpaqueCursorsUntilNullAndPreservesFilters() {
        val token = "строка+&/?=%2F"
        expect(null, page("001", next = token))
        expect(token, page("002", next = "second"))
        expect("second", page("003"))

        assertEquals(listOf("001", "002", "003"), search())
    }

    @Test
    fun expiredCursorDiscardsOldPagesAndRestartsWithoutCursor() {
        expect(null, page("old", next = "expired"))
        expect("expired", conflict("restart_search"))
        expect(null, page("new", next = "fresh", version = "v2"))
        expect("fresh", page("last", version = "v2"))

        assertEquals(listOf("new", "last"), search())
    }

    @Test
    fun searchNoticesKeepsOneDocumentForTwoLotsAndOnlyReturnsTheCompleteNewVersion() {
        expect(null, page("old", next = "expired"))
        expect("expired", conflict("restart_search"))
        val first = """
            {
              "results": [{
                "purchase_number": "007", "source": "eis_getDocsIP", "source_version": 3,
                "title": "Разработка", "price": "420000.50", "currency": "RUB",
                "lots": [{"id":"001","name":"Android","price":"120000.50","currency":"RUB"}, {"id":"002"}],
                "links": [{"name":"ТЗ","url":"https://example.invalid/spec"}], "package_complete": false
              }],
              "returned": 1, "total": 2, "total_is_exact": true, "next_cursor": "next", "data_version": "v2"
            }
        """.trimIndent()
        expect(null, withSuccess(first, MediaType.APPLICATION_JSON))
        expect("next", page("008", version = "v2"))

        val notices = client.searchNotices(BigDecimal("125000.75"), BigDecimal("500000"))
        assertEquals(listOf("007", "008"), notices.map { it.purchaseNumber })
        val notice = notices.first()
        assertEquals("3", notice.version)
        assertEquals("Разработка", notice.title)
        assertEquals(BigDecimal("420000.50"), notice.price)
        assertEquals("RUB", notice.currency?.currencyCode)
        val document = assertNotNull(notice.documents).single()
        assertEquals("ТЗ", document.name)
        assertEquals(URI("https://example.invalid/spec"), document.url)
        assertEquals(false, notice.packageComplete)
        val lots = assertNotNull(notice.lots)
        assertEquals(listOf("001", "002"), lots.map { it.sourceLotId })
        assertEquals(listOf("Android", null), lots.map { it.title })
        assertEquals(listOf(BigDecimal("120000.50"), null), lots.map { it.price })
        for (lot in lots) {
            assertNull(lot.lotNumber)
            assertNull(lot.reportedLotNumber)
        }
    }

    @Test
    fun secondExpiredCursorTerminatesTheSearch() {
        repeat(2) {
            expect(null, page("old", next = "expired"))
            expect("expired", conflict("restart_search"))
        }

        assertFailsWith<SprosRadarException> { search() }
    }

    @Test
    fun unrelatedConflictDoesNotRestartOrReturnPartialResults() {
        expect(null, page("001", next = "cursor"))
        expect("cursor", conflict("other"))

        assertFailsWith<SprosRadarException> { search() }
    }

    @Test
    fun cursorCycleStopsBeforeRequestingTheSamePageAgain() {
        expect(null, page("001", next = "A"))
        expect("A", page("002", next = "B"))
        expect("B", page("003", next = "A"))

        assertFailsWith<SprosRadarException> { search() }
    }

    @Test
    fun changedDataVersionRestartsEvenOnTheLastPage() {
        expect(null, page("old", next = "cursor"))
        expect("cursor", page("mixed", version = "v2"))
        expect(null, page("fresh", version = "v2"))

        assertEquals(listOf("fresh"), search())
    }

    @Test
    fun rebasedCursorForcesRestartEvenWhenVersionLooksUnchanged() {
        expect(null, page("old", next = "cursor"))
        expect("cursor", page("mixed", rebased = true))
        expect(null, page("fresh"))

        assertEquals(listOf("fresh"), search())
    }

    @Test
    fun incompleteExactTotalIsNotReturnedAsASuccess() {
        val first = """{"results":[{"purchase_number":"1"}],"total":3,"total_is_exact":true,"next_cursor":"A"}"""
        expect(null, withSuccess(first, MediaType.APPLICATION_JSON))
        expect("A", withSuccess("""{"results":[{"purchase_number":"2"}]}""", MediaType.APPLICATION_JSON))
        assertFailsWith<SprosRadarException> { search() }
    }

    @Test
    fun depthLimitCountsNoticesRatherThanLots() {
        repeat(10) { i ->
            val records = (1..20).joinToString(",") { n ->
                """{"purchase_number":"${20 * i + n}","lots":[{"name":"Android"},{"name":"iOS"}]}"""
            }
            val cursor = if (i == 9) "null" else "\"p${i + 1}\""
            val json = """{"results":[$records],"returned":20,"next_cursor":$cursor}"""
            expect(if (i == 0) null else "p$i", withSuccess(json, MediaType.APPLICATION_JSON), limit = 20)
        }
        val source = SprosRadarClient(builder, SprosRadarProperties(URI.create("https://example.invalid"), query, 20))
        assertEquals(400, source.search(BigDecimal("125000.75"), BigDecimal("500000")).size)
    }

    @Test
    fun searchOverTheDocumentedDepthDoesNotSpendTheRemainingQuota() {
        val first = """{"results":[{"purchase_number":"1"}],"total":201,"total_is_exact":true,"next_cursor":"A"}"""
        expect(null, withSuccess(first, MediaType.APPLICATION_JSON))
        assertFailsWith<SprosRadarException> { search() }
    }

    private fun search() = client.search(BigDecimal("125000.75"), BigDecimal("500000")).map { it.purchaseNumber }

    private fun expect(cursor: String?, response: ResponseCreator, limit: Int = 3) {
        server.expect { request ->
            assertEquals(HttpMethod.GET, request.method)
            assertEquals("https://example.invalid/api/tenders", request.uri.toString().substringBefore('?'))
            val expected = listOfNotNull(
                "q=$query", "law=223", "state=open", "price_min=125000.75", "price_max=500000", "limit=$limit",
                cursor?.let { "cursor=$it" },
            )
            val actual = request.uri.rawQuery.split('&').map { URLDecoder.decode(it, Charsets.UTF_8) }
            assertEquals(expected.sorted(), actual.sorted())
        }.andRespond(response)
    }

    private fun page(number: String, next: String? = null, version: String = "v1", rebased: Boolean = false): ResponseCreator {
        val cursor = next?.let { "\"$it\"" } ?: "null"
        val json = """
            {
              "results": [{"purchase_number": "$number"}],
              "next_cursor": $cursor,
              "data_version": "$version",
              "cursor_rebased": $rebased
            }
        """.trimIndent()
        return withSuccess(json, MediaType.APPLICATION_JSON)
    }

    private fun conflict(code: String) = withStatus(HttpStatus.CONFLICT)
        .contentType(MediaType.APPLICATION_JSON)
        .body("""{"error":{"code":"$code"}}""")
}
