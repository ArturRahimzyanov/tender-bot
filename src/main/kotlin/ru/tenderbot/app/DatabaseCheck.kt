package ru.tenderbot.app

import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.context.annotation.Profile
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component

@Component
@Profile("db-check")
internal class DatabaseCheck(private val jdbc: JdbcClient) : ApplicationRunner {
    override fun run(args: ApplicationArguments) {
        val info = jdbc.sql(
            """
            SELECT current_database() AS db, current_user AS role_name,
                   current_schema() AS schema_name, current_setting('server_version') AS pg_version
            """.trimIndent(),
        ).query { row, _ ->
            "PostgreSQL ${row.getString("pg_version")} · база ${row.getString("db")} · " +
                "роль ${row.getString("role_name")} · схема ${row.getString("schema_name")}"
        }.single()
        println(info)
    }
}
