package com.nexastream.app.providers.genga

import com.google.gson.annotations.SerializedName

data class GengaCastMember(
    @SerializedName("name")
    val name: String = "",
    @SerializedName("role")
    val role: String? = null,
    @SerializedName("avatar")
    val avatar: String? = null
)

data class GengaResourceDetector(
    @SerializedName("resourceId")
    val resourceId: String? = null,
    @SerializedName("name")
    val name: String? = null,
    @SerializedName("totalEpisode")
    val totalEpisode: Int? = null
)

data class GengaSubject(
    @SerializedName("id", alternate = ["subjectId"])
    val id: String = "",
    @SerializedName("name", alternate = ["title", "subjectName"])
    val name: String = "",
    @SerializedName("poster", alternate = ["cover", "img", "posterUrl"])
    val poster: String? = null,
    @SerializedName("originalPoster")
    val originalPoster: String? = null,
    @SerializedName("blurHash")
    val blurHash: String? = null,
    @SerializedName("averageHue")
    val averageHue: String? = null,
    @SerializedName("description", alternate = ["overview", "summary", "intro"])
    val description: String? = null,
    @SerializedName("rating", alternate = ["score", "rate", "imdbRating"])
    val rating: String? = null,
    @SerializedName("year", alternate = ["releaseYear", "releaseDate", "releaseTime"])
    val year: String? = null,
    @SerializedName("subjectType")
    val subjectType: Int? = 1,
    @SerializedName("isTvShow", alternate = ["is_tv", "tv"])
    val isTvShow: Boolean = false,
    @SerializedName("cast")
    val cast: List<GengaCastMember>? = null,
    @SerializedName("resourceDetectors")
    val resourceDetectors: List<GengaResourceDetector>? = null
)

data class GengaDataWrapper(
    @SerializedName("items", alternate = ["results", "subjects"])
    val items: List<GengaSubject>? = null,
    @SerializedName("list")
    val list: List<GengaSubject>? = null
)

data class GengaHomeResponse(
    @SerializedName("code")
    val code: Int = 0,
    @SerializedName("data")
    val data: GengaDataWrapper? = null
)

data class GengaSearchResponse(
    @SerializedName("code")
    val code: Int = 0,
    @SerializedName("data")
    val data: GengaDataWrapper? = null
)

data class GengaSearchSuggestionsResponse(
    @SerializedName("code")
    val code: Int = 0,
    @SerializedName("data")
    val data: List<String>? = null
)

data class GengaSubjectDetailResponse(
    @SerializedName("code")
    val code: Int = 0,
    @SerializedName("data")
    val data: GengaSubject? = null,
    @SerializedName("seasonList", alternate = ["seasons"])
    val seasonList: List<GengaSeason>? = null
)

data class GengaSeason(
    @SerializedName("seasonNumber", alternate = ["season", "se"])
    val seasonNumber: Int = 1,
    @SerializedName("poster", alternate = ["cover", "img"])
    val poster: String? = null,
    @SerializedName("episodes", alternate = ["episodeList", "eps", "allEp", "epList"])
    val episodeList: List<GengaEpisode>? = null,
    @SerializedName("resolutions")
    val resolutions: List<Int>? = null,
    @SerializedName("resolutionEpCounts")
    val resolutionEpCounts: Map<String, Int>? = null
)

data class GengaEpisode(
    @SerializedName("episodeNumber", alternate = ["episode", "ep"])
    val episodeNumberStr: String? = "1",
    @SerializedName("title")
    val title: String? = null,
    @SerializedName("poster", alternate = ["cover", "img"])
    val poster: String? = null,
    @SerializedName("id", alternate = ["episodeId"])
    val id: String? = null
) {
    val episodeNumberInt: Int
        get() = episodeNumberStr?.toIntOrNull() ?: 1
}

data class GengaSeasonData(
    @SerializedName("seasons", alternate = ["seasonList", "list"])
    val seasons: List<GengaSeason>? = null
)

data class GengaEpisodesResponse(
    @SerializedName("code")
    val code: Int = 0,
    @SerializedName("data")
    val data: GengaSeasonData? = null
)

data class GengaSubtitle(
    @SerializedName("language", alternate = ["lanName", "lan"])
    val language: String? = null,
    @SerializedName("url")
    val url: String? = null
)

data class GengaStreamItem(
    @SerializedName("quality")
    val quality: String? = null,
    @SerializedName("url", alternate = ["src"])
    val url: String? = null,
    @SerializedName("size")
    val size: String? = null,
    @SerializedName("cookie")
    val cookie: String? = null
)

data class GengaPlayData(
    @SerializedName("streamUrl", alternate = ["url", "link", "playUrl"])
    val streamUrl: String? = null,
    @SerializedName("cookie", alternate = ["signCookie"])
    val cookie: String? = null,
    @SerializedName("resolutions")
    val resolutions: String? = null,
    @SerializedName("subtitles", alternate = ["subTitleList"])
    val subtitles: List<GengaSubtitle>? = null,
    @SerializedName("streamList", alternate = ["servers", "streams"])
    val servers: List<GengaStreamItem>? = null
)

data class GengaPlayInfo(
    @SerializedName("code")
    val code: Int = 0,
    @SerializedName("url")
    val url: String? = null,
    @SerializedName("cookie")
    val cookie: String? = null,
    @SerializedName("resolutions")
    val resolutions: String? = null,
    @SerializedName("streamList")
    val streamList: List<GengaStreamItem>? = null,
    @SerializedName("subtitles")
    val subtitles: List<GengaSubtitle>? = null,
    @SerializedName("data")
    val data: GengaPlayData? = null
) {
    val effectiveStreamUrl: String?
        get() = url ?: data?.streamUrl

    val effectiveCookie: String?
        get() = cookie ?: data?.cookie

    val effectiveStreamList: List<GengaStreamItem>
        get() = streamList ?: data?.servers.orEmpty()

    val effectiveSubtitles: List<GengaSubtitle>
        get() = subtitles ?: data?.subtitles.orEmpty()
}

data class GengaUser(
    @SerializedName("username")
    val username: String? = null,
    @SerializedName("nickname")
    val nickname: String? = null,
    @SerializedName("avatar")
    val avatar: String? = null,
    @SerializedName("email")
    val email: String? = null,
    @SerializedName("vip")
    val vip: Int? = 0,
    @SerializedName("userId")
    val userId: String? = null,
    @SerializedName("vipExpire")
    val vipExpire: String? = null,
    @SerializedName("vipDaysLeft")
    val vipDaysLeft: Int? = 0,
    @SerializedName("vipPoint")
    val vipPoint: Int? = 0
)

data class GengaUserInfoResponse(
    @SerializedName("logged_in")
    val loggedIn: Boolean = false,
    @SerializedName("mode")
    val mode: String? = null,
    @SerializedName("user")
    val user: GengaUser? = null,
    @SerializedName("session_id")
    val sessionId: String? = null
)
