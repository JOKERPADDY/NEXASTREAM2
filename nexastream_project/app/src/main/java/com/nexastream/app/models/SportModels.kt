package com.nexastream.app.models

import com.nexastream.app.adapters.AppAdapter
import java.io.Serializable

data class SportMatch(
    val id: String,
    val title: String,
    val homeTeam: String,
    val awayTeam: String,
    val league: String,
    val status: String,
    val time: String,
    val score: String,
    val sport: String,
    var poster: String? = null,
    val date: Long? = null,
    val sources: List<MatchSource> = emptyList(),
    override var isSelected: Boolean = false
) : AppAdapter.Item, Serializable {
    override lateinit var itemType: AppAdapter.Type

    data class MatchSource(
        val source: String,
        val id: String
    ) : Serializable
}

val SportMatch.isLiveMatch: Boolean
    get() {
        val upper = status.uppercase().trim()
        return upper == "LIVE" ||
                upper.contains("MIN") ||
                upper.contains("'") ||
                upper == "IN PROGRESS" ||
                upper == "1ST HALF" ||
                upper == "2ND HALF" ||
                upper == "HT" ||
                (!upper.contains("UPCOMING") && !upper.contains("NS") && !upper.contains("SCHEDULED") && !upper.contains("NOT STARTED") && !upper.contains("FT") && !upper.contains("FINISHED") && upper.isNotBlank())
    }

data class SportStream(
    val id: String,
    val streamNo: Int,
    val language: String,
    val hd: Boolean,
    val embedUrl: String,
    val source: String,
    val thumbnail: String? = null,
    val healthScore: Int? = null
) : Serializable
