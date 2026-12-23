package ru.tenderbot.data.source.sprosradar.dto

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class TenderDto(
    @param:JsonProperty("purchase_number") val purchaseNumber: String? = null,
    @param:JsonProperty("legal_regime") val legalRegime: String? = null,
    @param:JsonProperty("source_version") val sourceVersion: String? = null,
    @param:JsonProperty("canonical_url") val canonicalUrl: String? = null,
    @param:JsonProperty("sprosradar_url") val sprosRadarUrl: String? = null,
    @param:JsonProperty("application_deadline") val applicationDeadline: String? = null,
    val source: String? = null,
    val title: String? = null,
    val price: String? = null,
    val currency: String? = null,
    val currentness: CurrentnessDto? = null,
    val lots: List<LotDto>? = null,
    val links: List<DocumentDto>? = null,
    @param:JsonProperty("package_complete") val packageComplete: Boolean? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class CurrentnessDto(val state: String? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class LotDto(
    val id: String? = null,
    val name: String? = null,
    val price: String? = null,
    val currency: String? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class DocumentDto(
    val name: String? = null,
    val url: String? = null,
)
