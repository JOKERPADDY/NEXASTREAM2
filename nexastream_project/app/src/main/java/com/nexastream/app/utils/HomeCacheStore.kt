package com.nexastream.app.utils

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.nexastream.app.adapters.AppAdapter
import com.nexastream.app.models.Category
import com.nexastream.app.models.Episode
import com.nexastream.app.models.Movie
import com.nexastream.app.models.Season
import com.nexastream.app.models.SportMatch
import com.nexastream.app.models.TvShow
import com.nexastream.app.models.WatchItem
import com.nexastream.app.providers.Provider
import com.nexastream.app.providers.VersionedHomeCache
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object HomeCacheStore {
    private val gson = Gson()
    private val memoryCache = ConcurrentHashMap<String, List<CachedCategory>>()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun read(context: Context, provider: Provider): List<Category>? {
        val cacheKey = cacheKey(provider)
        memoryCache[cacheKey]?.let { payload ->
            return payload.toCategories()
        }

        val file = cacheFile(context, cacheKey)
        if (!file.exists()) return null

        return runCatching {
            val type = object : TypeToken<List<CachedCategory>>() {}.type
            val payload: List<CachedCategory> = gson.fromJson(file.readText(), type)
            memoryCache[cacheKey] = payload
            payload.toCategories()
        }.recoverCatching {
            memoryCache.remove(cacheKey)
            runCatching { file.delete() }
            null
        }.getOrNull()
    }

    fun write(context: Context, provider: Provider, categories: List<Category>) {
        runCatching {
            val cacheKey = cacheKey(provider)
            // Keep all rich TV category rows in cache (up to 30) for instant startup & offline card loading.
            val essentialCategories = categories.withIndex()
                .sortedWith(
                    compareBy<IndexedValue<Category>> { cachePriority(it.value.name) }
                        .thenBy { it.index }
                )
                .take(30)
                .map { it.value }
            val payload = essentialCategories.map { CachedCategory.from(it) }
            memoryCache[cacheKey] = payload
            ioScope.launch {
                runCatching {
                    cacheFile(context, cacheKey).apply {
                        parentFile?.mkdirs()
                        writeText(gson.toJson(payload))
                    }
                }
            }
        }
    }

    private fun cachePriority(name: String): Int {
        val normalized = name.trim()
        return when {
            normalized.isEmpty() || normalized.equals("Movies Banner", ignoreCase = true) ||
                normalized.equals("Series Banner", ignoreCase = true) ||
                (normalized.endsWith("Banner", ignoreCase = true) &&
                    !normalized.contains("Kids", ignoreCase = true) &&
                    !normalized.contains("Anime", ignoreCase = true)) -> 0
            normalized.equals("Live Sports", ignoreCase = true) ||
                normalized.equals("Live Sports (CDN)", ignoreCase = true) -> 1
            normalized.equals("Livestream", ignoreCase = true) ||
                normalized.startsWith("Livestream", ignoreCase = true) ||
                normalized.equals("CDN Live Channels", ignoreCase = true) ||
                normalized.equals("CDN Live TV & Channels", ignoreCase = true) ||
                normalized.equals("Live Channels", ignoreCase = true) ||
                normalized.equals("Live Sports & TV", ignoreCase = true) -> 2
            normalized.equals("Upcoming Matches", ignoreCase = true) ||
                normalized.equals("Upcoming Sports", ignoreCase = true) ||
                normalized.equals("Upcoming & Recent", ignoreCase = true) ||
                normalized.equals("Daily Agenda", ignoreCase = true) -> 3
            normalized.contains("recommended", ignoreCase = true) ||
                normalized.startsWith("Because You Watched", ignoreCase = true) -> 4
            else -> 5
        }
    }

    fun clear(context: Context, provider: Provider) {
        val cacheKey = cacheKey(provider)
        memoryCache.remove(cacheKey)
        cacheFile(context, cacheKey).delete()
    }

    private fun cacheFile(context: Context, cacheKey: String): File {
        val safeName = cacheKey.replace(Regex("[^a-zA-Z0-9._-]+"), "_")
        return File(context.filesDir, "home-cache/$safeName.json")
    }

    private fun cacheKey(provider: Provider): String {
        val baseUrlKey = provider.baseUrl.trim().trimEnd('/')
        return buildList {
            add(provider.name)
            if (baseUrlKey.isNotEmpty()) {
                add(baseUrlKey)
            }
            (provider as? VersionedHomeCache)?.homeCacheVersion?.let { add(it) }
        }.joinToString("__")
    }

    private fun List<CachedCategory>.toCategories(): List<Category> {
        return mapNotNull { it.toCategoryOrNull() }
    }

    private data class CachedCategory(
        val name: String,
        val list: List<CachedItem>,
    ) {
        fun toCategoryOrNull(): Category? {
            val items = list.mapNotNull { it.toItemOrNull() }
            return Category(name = name, list = items)
        }

        companion object {
            fun from(category: Category): CachedCategory {
                return CachedCategory(
                    name = category.name,
                    list = category.list.mapNotNull(CachedItem::from)
                )
            }
        }
    }

    private data class CachedItem(
        val type: String,
        val id: String,
        val title: String? = null,
        val overview: String? = null,
        val released: String? = null,
        val runtime: Int? = null,
        val trailer: String? = null,
        val quality: String? = null,
        val rating: Double? = null,
        val poster: String? = null,
        val banner: String? = null,
        val episodeNumber: Int? = null,
        val tvShowId: String? = null,
        val tvShowTitle: String? = null,
        val tvShowPoster: String? = null,
        val tvShowBanner: String? = null,
        val seasonId: String? = null,
        val seasonNumber: Int? = null,
        val seasonTitle: String? = null,
        val seasonPoster: String? = null,
        val homeTeam: String? = null,
        val awayTeam: String? = null,
        val league: String? = null,
        val matchStatus: String? = null,
        val matchTime: String? = null,
        val score: String? = null,
        val sport: String? = null,
        val matchDate: Long? = null,
        val matchSources: List<SportMatch.MatchSource>? = null,
        val lastPlaybackPositionMillis: Long? = null,
        val durationMillis: Long? = null,
        val lastEngagementTimeUtcMillis: Long? = null,
    ) {
        fun toItemOrNull(): AppAdapter.Item? {
            val watchHistory =
                if (
                    lastPlaybackPositionMillis != null &&
                    durationMillis != null &&
                    durationMillis > 0 &&
                    lastEngagementTimeUtcMillis != null
                ) {
                    WatchItem.WatchHistory(
                        lastEngagementTimeUtcMillis = lastEngagementTimeUtcMillis,
                        lastPlaybackPositionMillis = lastPlaybackPositionMillis,
                        durationMillis = durationMillis,
                    )
                } else null
            return when (type) {
                "movie" -> Movie(
                    id = id,
                    title = title.orEmpty(),
                    overview = overview,
                    released = released,
                    runtime = runtime,
                    trailer = trailer,
                    quality = quality,
                    rating = rating,
                    poster = poster,
                    banner = banner,
                ).apply {
                    this.watchHistory = watchHistory
                }

                "tv" -> TvShow(
                    id = id,
                    title = title.orEmpty(),
                    overview = overview,
                    released = released,
                    runtime = runtime,
                    trailer = trailer,
                    quality = quality,
                    rating = rating,
                    poster = poster,
                    banner = banner,
                )

                "sport" -> {
                    val staleMatch = matchDate?.let { date ->
                        date > 0L && date < System.currentTimeMillis() - 3 * 60 * 60 * 1000L
                    } == true
                    if (staleMatch) null else SportMatch(
                        id = id,
                        title = title.orEmpty(),
                        homeTeam = homeTeam.orEmpty(),
                        awayTeam = awayTeam.orEmpty(),
                        league = league.orEmpty(),
                        status = matchStatus ?: "UPCOMING",
                        time = matchTime ?: "Upcoming",
                        score = score ?: "vs",
                        sport = sport.orEmpty(),
                        poster = poster,
                        date = matchDate,
                        sources = matchSources.orEmpty(),
                    )
                }

                "episode" -> Episode(
                    id = id,
                    number = episodeNumber ?: 0,
                    title = title,
                    released = released,
                    poster = poster,
                    overview = overview,
                    tvShow = tvShowId?.let {
                        TvShow(
                            id = it,
                            title = tvShowTitle.orEmpty(),
                            poster = tvShowPoster,
                            banner = tvShowBanner,
                        )
                    },
                    season = seasonId?.let {
                        Season(
                            id = it,
                            number = seasonNumber ?: 0,
                            title = seasonTitle.orEmpty(),
                            poster = seasonPoster,
                        )
                    }
                ).apply {
                    this.watchHistory = watchHistory
                }

                else -> null
            }
        }

        companion object {
            fun from(item: AppAdapter.Item): CachedItem? {
                return when (item) {
                    is Movie -> CachedItem(
                        type = "movie",
                        id = item.id,
                        title = item.title,
                        overview = item.overview,
                        released = item.released?.format("yyyy-MM-dd"),
                        runtime = item.runtime,
                        trailer = item.trailer,
                        quality = item.quality,
                        rating = item.rating,
                        poster = item.poster,
                        banner = item.banner,
                        lastPlaybackPositionMillis = item.watchHistory?.lastPlaybackPositionMillis,
                        durationMillis = item.watchHistory?.durationMillis,
                        lastEngagementTimeUtcMillis = item.watchHistory?.lastEngagementTimeUtcMillis,
                    )

                    is TvShow -> CachedItem(
                        type = "tv",
                        id = item.id,
                        title = item.title,
                        overview = item.overview,
                        released = item.released?.format("yyyy-MM-dd"),
                        runtime = item.runtime,
                        trailer = item.trailer,
                        quality = item.quality,
                        rating = item.rating,
                        poster = item.poster,
                        banner = item.banner,
                    )

                    is Episode -> CachedItem(
                        type = "episode",
                        id = item.id,
                        title = item.title,
                        overview = item.overview,
                        released = item.released?.format("yyyy-MM-dd"),
                        poster = item.poster,
                        episodeNumber = item.number,
                        tvShowId = item.tvShow?.id,
                        tvShowTitle = item.tvShow?.title,
                        tvShowPoster = item.tvShow?.poster,
                        tvShowBanner = item.tvShow?.banner,
                        seasonId = item.season?.id,
                        seasonNumber = item.season?.number,
                        seasonTitle = item.season?.title,
                        seasonPoster = item.season?.poster,
                        lastPlaybackPositionMillis = item.watchHistory?.lastPlaybackPositionMillis,
                        durationMillis = item.watchHistory?.durationMillis,
                        lastEngagementTimeUtcMillis = item.watchHistory?.lastEngagementTimeUtcMillis,
                    )

                    is SportMatch -> CachedItem(
                        type = "sport",
                        id = item.id,
                        title = item.title,
                        poster = item.poster,
                        homeTeam = item.homeTeam,
                        awayTeam = item.awayTeam,
                        league = item.league,
                        matchStatus = item.status,
                        matchTime = item.time,
                        score = item.score,
                        sport = item.sport,
                        matchDate = item.date,
                        matchSources = item.sources,
                    )

                    else -> null
                }
            }
        }
    }
}
