package ru.tenderbot.data.jdbc

import org.springframework.data.repository.CrudRepository

internal interface TenderRepository : CrudRepository<TenderRow, Long>, TenderUpsert {
    fun findByPrimaryPlatformAndPurchaseNumber(primaryPlatform: String, purchaseNumber: String): TenderRow?
}
