package ru.tenderbot.data.source.sprosradar.dto

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class SearchResponseDto(
    val results: List<TenderDto>,
    val total: Long? = null,
    val returned: Int? = null,
    @param:JsonProperty("next_cursor") val nextCursor: String? = null,
    @param:JsonProperty("data_version") val dataVersion: String? = null,
    @param:JsonProperty("cursor_rebased") val cursorRebased: Boolean? = null,
    @param:JsonProperty("total_is_exact") val totalIsExact: Boolean? = null,
)
