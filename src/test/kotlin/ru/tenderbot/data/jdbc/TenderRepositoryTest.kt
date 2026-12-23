package ru.tenderbot.data.jdbc

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.getBean
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import ru.tenderbot.domain.model.TenderKey
import ru.tenderbot.domain.model.TenderLot

@Tag("jdbc")
class TenderRepositoryTest {
    @Test
    fun createsReadsAndUpdatesTheSameTender() = withPostgres { context ->
        val repository = context.getBean<TenderRepository>()
        val draft = TenderRow(primaryPlatform = "eis", purchaseNumber = "007")
        val saved = repository.save(draft)
        val id = assertNotNull(saved.id)
        assertNull(draft.id)
        assertEquals(draft.copy(id = id), saved)
        println("После INSERT · $draft → $saved")

        val loaded = repository.findById(id).orElseThrow()
        assertEquals(saved, loaded)
        assertEquals(saved, repository.findByPrimaryPlatformAndPurchaseNumber("eis", "007"))
        assertNull(repository.findByPrimaryPlatformAndPurchaseNumber("other", "007"))

        val changed = loaded.copy(purchaseNumber = "008")
        repository.save(changed)
        val reloaded = repository.findById(id).orElseThrow()
        assertEquals(changed, reloaded)
        assertNull(repository.findByPrimaryPlatformAndPurchaseNumber("eis", "007"))
        assertEquals(changed, repository.findByPrimaryPlatformAndPurchaseNumber("eis", "008"))
        val count = repository.count()
        assertEquals(1L, count)
        println("После UPDATE и повторного чтения · $reloaded · строк в tenders — $count")
    }

    @Test
    fun repeatedImportReusesIdWithoutRewritingTheRow() = withPostgres { context ->
        val repository = context.getBean<TenderRepository>()
        val jdbc = context.getBean<JdbcClient>()
        val lot = TenderLot(
            source = "sprosradar",
            title = "Приложение",
            primaryPlatform = "eis",
            purchaseNumber = "007",
        )
        val id = repository.upsert(assertNotNull(lot.tenderKey))
        fun rowVersion() = jdbc.sql("SELECT xmin::text FROM tenders WHERE id = :id")
            .param("id", id).query(String::class.java).single()

        val before = rowVersion()
        val revision = lot.copy(source = "another", purchaseNumber = " 007 ", lotNumber = "2", version = "3")
        val repeatedId = repository.upsert(assertNotNull(revision.tenderKey))
        assertEquals(id, repeatedId)
        assertEquals(before, rowVersion())
        assertEquals(TenderRow(id, "eis", "007"), repository.findById(id).orElseThrow())
        assertEquals(1L, repository.count())
        println("Повтор импорта · ID $id → $repeatedId · версия строки не изменилась")

        val otherPlatform = repository.upsert(assertNotNull(TenderKey.from("other", "007")))
        val otherNumber = repository.upsert(assertNotNull(TenderKey.from("eis", "7")))
        assertEquals(3, setOf(id, otherPlatform, otherNumber).size)
        assertEquals(3L, repository.count())
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun competingImportWaitsForCommitOrRollback(rollback: Boolean) = withPostgres { context ->
        val repository = context.getBean<TenderRepository>()
        val jdbc = context.getBean<JdbcClient>()
        val transaction = TransactionTemplate(context.getBean<PlatformTransactionManager>())
        val key = assertNotNull(TenderKey.from("eis", "007"))

        Executors.newSingleThreadExecutor().use { worker ->
            val (firstId, competing) = checkNotNull(transaction.execute { status ->
                val first = repository.upsert(key)
                val second = worker.submit<Long> { repository.upsert(key) }

                // Дожидаемся реального ожидания блокировки в PostgreSQL перед завершением первой транзакции.
                await().pollInSameThread().atMost(5, TimeUnit.SECONDS).until {
                    jdbc.sql(
                        """
                        SELECT EXISTS (
                            SELECT 1 FROM pg_locks
                            WHERE NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid))
                        )
                        """.trimIndent(),
                    ).query(Boolean::class.javaObjectType).single()
                }
                if (rollback) status.setRollbackOnly()
                first to second
            })

            val secondId = competing.get(5, TimeUnit.SECONDS)
            if (rollback) assertNotEquals(firstId, secondId) else assertEquals(firstId, secondId)
            assertEquals(TenderRow(secondId, "eis", "007"), repository.findById(secondId).orElseThrow())
            assertEquals(1L, repository.count())
            println("Параллельная вставка · откат первой = $rollback · ID $firstId и $secondId · одна строка")
        }
    }
}
