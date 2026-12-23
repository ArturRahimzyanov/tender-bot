package ru.tenderbot

import com.zaxxer.hikari.HikariDataSource
import java.math.BigDecimal
import java.time.Duration
import javax.sql.DataSource
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.getBean
import org.springframework.beans.factory.getBeansOfType
import org.springframework.boot.DefaultApplicationArguments
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy
import org.springframework.boot.runApplication
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.jdbc.core.simple.JdbcClient
import ru.tenderbot.app.DatabaseCheck
import ru.tenderbot.app.ExportDemo
import ru.tenderbot.app.config.CollectionProperties
import ru.tenderbot.data.jdbc.NoticeSnapshotRepository
import ru.tenderbot.data.jdbc.TenderRepository

@ExtendWith(OutputCaptureExtension::class)
class TenderBotApplicationTest {
    @Test
    fun loadsDefaultsAndRunsLocalDemo(output: CapturedOutput) {
        runApplication<TenderBotApplication>().use { context ->
            assertTrue(context.getBeansOfType<DataSource>().isEmpty())
            assertTrue(context.getBeansOfType<Flyway>().isEmpty())
            assertTrue(context.getBeansOfType<TenderRepository>().isEmpty())
            assertTrue(context.getBeansOfType<NoticeSnapshotRepository>().isEmpty())
            assertTrue(context.getBeansOfType<DatabaseCheck>().isEmpty())
            val settings = context.getBean<CollectionProperties>()
            assertEquals(Duration.ofHours(12), settings.interval)
            assertEquals(BigDecimal("100000"), settings.minPriceRub)
            assertEquals(BigDecimal("500000"), settings.maxPriceRub)
            assertContains(output.out, "Выбрана выгрузка CSV без авторизации.")
        }
    }

    @Test
    fun refusesToSaveWithoutPostgresOrWithRawOutput() {
        runApplication<TenderBotApplication>().use { context ->
            val demo = context.getBean<ExportDemo>()
            val missingDatabase = assertFailsWith<IllegalArgumentException> {
                demo.run(DefaultApplicationArguments("--sprosradar", "--save"))
            }
            assertContains(missingDatabase.message.orEmpty(), "postgres")
            val incompatible = assertFailsWith<IllegalArgumentException> {
                demo.run(DefaultApplicationArguments("--sprosradar", "--raw", "--save"))
            }
            assertContains(incompatible.message.orEmpty(), "--raw")
        }
    }

    @Test
    fun postgresProfileStartsFlywayWithTheJdbcDataSource() {
        var initializedFlyway: Flyway? = null
        runApplication<TenderBotApplication>(
            "--spring.profiles.active=postgres",
            "--spring.datasource.url=jdbc:postgresql://127.0.0.1:1/test",
            "--spring.datasource.password=unused",
        ) {
            // Перехватываем вызов миграции, чтобы тест конфигурации работал без PostgreSQL.
            addInitializers(ApplicationContextInitializer<ConfigurableApplicationContext> { context ->
                context.beanFactory.registerSingleton("testMigrationStrategy", FlywayMigrationStrategy {
                    initializedFlyway = it
                })
            })
        }.use { context ->
            val pool = assertIs<HikariDataSource>(context.getBean<DataSource>())
            assertEquals("TenderBotPool", pool.poolName)
            assertEquals("tenderbot", pool.username)
            assertEquals(3, pool.maximumPoolSize)
            assertEquals(5000L, pool.connectionTimeout)
            assertEquals(1, context.getBeansOfType<JdbcClient>().size)
            assertEquals(1, context.getBeansOfType<TenderRepository>().size)
            assertEquals(1, context.getBeansOfType<NoticeSnapshotRepository>().size)
            val flyway = context.getBean<Flyway>()
            assertSame(flyway, initializedFlyway)
            assertSame(pool, flyway.configuration.dataSource)
            assertTrue(context.getBeansOfType<DatabaseCheck>().isEmpty())
        }
    }

    @Test
    fun commandLineSettingsReachTheDemo(output: CapturedOutput) {
        runApplication<TenderBotApplication>(
            "--tenderbot.collection.interval=45m",
            "--tenderbot.collection.min-price-rub=125000.50",
        ).use {
            assertContains(output.out, "Бюджет 125000.50–500000 ₽, интервал 45m.")
        }
    }
}
