package ru.tenderbot.data.source.sprosradar

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import ru.tenderbot.data.source.sprosradar.dto.SearchResponseDto
import tools.jackson.databind.DatabindException
import tools.jackson.databind.DeserializationFeature
import tools.jackson.module.kotlin.jacksonMapperBuilder
import tools.jackson.module.kotlin.readValue

class SearchResponseDtoTest {
    // Включаем строгий режим, чтобы проверить @JsonIgnoreProperties на каждом уровне.
    private val jackson = jacksonMapperBuilder()
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .build()

    @Test
    fun readsSnakeCaseAndNestedListsIgnoringExtraFields() {
        val page = jackson.readValue<SearchResponseDto>(
            """
            {
              "total": 5, "returned": 1, "next_cursor": "next", "extra": true,
              "results": [{
                "purchase_number": "00042", "legal_regime": "223", "source_version": 2,
                "application_deadline": "2030-01-02T10:00:00", "package_complete": true, "extra": 1,
                "currentness": {"state": "open", "live_rechecked": false},
                "lots": [{"id": null, "price": "120000.50", "currency": "RUB", "extra": 1}],
                "links": [{"name": "ТЗ", "url": "https://example.invalid/spec", "access_verified": false}]
              }]
            }
            """.trimIndent(),
        )

        assertEquals(5L, page.total)
        assertEquals(1, page.returned)
        assertEquals("next", page.nextCursor)
        val tender = page.results.single()
        assertEquals("00042", tender.purchaseNumber)
        assertEquals("223", tender.legalRegime)
        assertEquals("2", tender.sourceVersion)
        assertEquals("2030-01-02T10:00:00", tender.applicationDeadline)
        assertEquals(true, tender.packageComplete)
        assertEquals("open", tender.currentness?.state)
        assertEquals("120000.50", tender.lots?.single()?.price)
        assertEquals("ТЗ", tender.links?.single()?.name)
    }

    @Test
    fun missingOrNullCollectionsStayUnknownWhileEmptyListsStayEmpty() {
        val page = jackson.readValue<SearchResponseDto>(
            """{"results":[{}, {"lots":null,"links":null}, {"lots":[],"links":[]}]}""",
        )
        assertNull(page.nextCursor)
        val notices = page.results
        for (notice in notices.take(2)) {
            assertNull(notice.lots)
            assertNull(notice.links)
            assertNull(notice.packageComplete)
        }
        assertEquals(emptyList(), notices[2].lots)
        assertEquals(emptyList(), notices[2].links)
    }

    @Test
    fun onlyAnExplicitEmptyArrayMeansNoResults() {
        assertTrue(jackson.readValue<SearchResponseDto>("""{"results":[]}""").results.isEmpty())
        for (invalid in listOf("{}", """{"results":null}""", """{"results":[null]}""")) {
            assertFailsWith<DatabindException> { jackson.readValue<SearchResponseDto>(invalid) }
        }
    }
}
