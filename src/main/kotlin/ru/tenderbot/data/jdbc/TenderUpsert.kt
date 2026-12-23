package ru.tenderbot.data.jdbc

import kotlin.jvm.optionals.getOrNull
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import ru.tenderbot.domain.model.TenderKey

internal interface TenderUpsert {
    /** Создаёт закупку или возвращает существующий ID без перезаписи строки. */
    fun upsert(key: TenderKey): Long
}

@Transactional(isolation = Isolation.READ_COMMITTED)
internal class TenderUpsertImpl(private val jdbc: JdbcClient) : TenderUpsert {
    override fun upsert(key: TenderKey): Long {
        val params = mapOf("platform" to key.primaryPlatform, "number" to key.purchaseNumber)

        // Если между INSERT и SELECT ключ успели удалить или изменить, повторяем один раз.
        repeat(2) {
            val inserted = jdbc.sql(
                """
                INSERT INTO tenders (primary_platform, purchase_number)
                VALUES (:platform, :number)
                ON CONFLICT (primary_platform, purchase_number) DO NOTHING
                RETURNING id
                """.trimIndent(),
            ).params(params).query(Long::class.javaObjectType).optional().getOrNull()
            if (inserted != null) return inserted

            // Отдельная команда при READ COMMITTED увидит результат параллельной вставки.
            val existing = jdbc.sql(
                """
                SELECT id FROM tenders
                WHERE primary_platform = :platform AND purchase_number = :number
                FOR KEY SHARE
                """.trimIndent(),
            ).params(params).query(Long::class.javaObjectType).optional().getOrNull()
            if (existing != null) return existing
        }
        error("Ключ закупки изменился или исчез во время импорта")
    }
}
