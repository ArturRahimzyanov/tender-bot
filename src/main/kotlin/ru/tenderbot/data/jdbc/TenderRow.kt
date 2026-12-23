package ru.tenderbot.data.jdbc

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table

@Table("tenders")
internal data class TenderRow(
    @Id val id: Long? = null,
    val primaryPlatform: String,
    val purchaseNumber: String,
)
