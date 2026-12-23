package ru.tenderbot.data.jdbc

import java.util.UUID
import org.springframework.boot.runApplication
import org.springframework.context.ConfigurableApplicationContext
import org.testcontainers.postgresql.PostgreSQLContainer
import ru.tenderbot.TenderBotApplication

internal fun withPostgres(test: (ConfigurableApplicationContext) -> Unit) {
    PostgreSQLContainer("postgres:17.12-alpine").use { postgres ->
        postgres.withPassword(UUID.randomUUID().toString())
        postgres.start()
        runApplication<TenderBotApplication>(
            "--spring.profiles.active=postgres",
            "--spring.datasource.url=${postgres.jdbcUrl}",
            "--spring.datasource.username=${postgres.username}",
            "--spring.datasource.password=${postgres.password}",
            "--logging.level.org.springframework.jdbc.core.JdbcTemplate=DEBUG",
        ).use(test)
    }
}
