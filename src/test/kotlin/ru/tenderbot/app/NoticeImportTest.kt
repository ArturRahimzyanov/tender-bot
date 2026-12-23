package ru.tenderbot.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.jupiter.api.Tag
import org.springframework.beans.factory.getBean
import org.springframework.boot.DefaultApplicationArguments
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.anything
import org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import ru.tenderbot.app.config.CollectionProperties
import ru.tenderbot.app.config.SprosRadarProperties
import ru.tenderbot.data.jdbc.NoticeSnapshotRepository
import ru.tenderbot.data.jdbc.withPostgres
import ru.tenderbot.data.source.sprosradar.SprosRadarClient
import ru.tenderbot.data.source.sprosradar.SprosRadarException

@Tag("jdbc")
class NoticeImportTest {
    @Test
    fun savesOnlyCompleteSearchesAndKeepsOneSharedAttachmentOnRepeat() = withPostgres { context ->
        val notice = """
            {
              "purchase_number":"007", "source":"eis_getDocsIP", "source_version":"1", "legal_regime":"223",
              "title":"Разработка", "price":"300000", "currency":"RUB", "currentness":{"state":"open"},
              "lots":[{"id":"a","name":"Android"},{"id":"b","name":"iOS"}],
              "links":[{"name":"ТЗ","url":"https://example.invalid/spec"}], "package_complete":false
            }
        """.trimIndent()
        val builder = context.getBean<RestClient.Builder>()
        val server = MockRestServiceServer.bindTo(builder).build()
        val firstPage = """{"results":[$notice],"next_cursor":"next"}"""
        server.expect(anything()).andRespond(withSuccess(firstPage, MediaType.APPLICATION_JSON))
        server.expect(queryParam("cursor", "next")).andRespond(withStatus(HttpStatus.BAD_REQUEST))
        repeat(2) {
            server.expect(anything()).andRespond(withSuccess("""{"results":[$notice]}""", MediaType.APPLICATION_JSON))
        }

        val demo = ExportDemo(
            context.getBean<CollectionProperties>(),
            SprosRadarClient(builder, context.getBean<SprosRadarProperties>()),
            context.getBean<NoticeSnapshotRepository>(),
        )
        val args = DefaultApplicationArguments("--sprosradar", "--save")
        val jdbc = context.getBean<JdbcClient>()
        fun count(table: String) = jdbc.sql("SELECT count(*) FROM $table").query(Long::class.javaObjectType).single()

        assertEquals(400, assertFailsWith<SprosRadarException> { demo.run(args) }.status)
        assertEquals(0L, count("tenders"))
        assertEquals(0L, count("notice_snapshots"))

        repeat(2) { demo.run(args) }
        server.verify()
        assertEquals(1L, count("tenders"))
        val snapshots = jdbc.sql("SELECT package_complete FROM notice_snapshots")
        assertEquals(listOf(false), snapshots.query(Boolean::class.javaObjectType).list())
        assertEquals(0L, count("lots"))
        assertEquals(2L, count("lot_rows"))
        val ids = jdbc.sql("SELECT source_lot_id FROM lot_rows WHERE lot_number IS NULL ORDER BY source_lot_id")
        assertEquals(listOf("a", "b"), ids.query(String::class.java).list())
        assertEquals("ТЗ", jdbc.sql("SELECT name FROM attachments").query(String::class.java).single())
    }
}
