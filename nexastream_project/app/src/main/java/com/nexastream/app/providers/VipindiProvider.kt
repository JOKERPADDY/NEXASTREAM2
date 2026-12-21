package com.nexastream.app.providers

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.nexastream.app.adapters.AppAdapter
import com.nexastream.app.models.Category
import com.nexastream.app.models.Episode
import com.nexastream.app.models.Genre
import com.nexastream.app.models.Movie
import com.nexastream.app.models.People
import com.nexastream.app.models.SearchFilters
import com.nexastream.app.models.Season
import com.nexastream.app.models.Show
import com.nexastream.app.models.TvShow
import com.nexastream.app.models.Video
import com.nexastream.app.utils.DnsResolver
import com.tanasi.retrofit_jsoup.converter.JsoupConverterFactory
import okhttp3.OkHttpClient
import org.jsoup.nodes.Document
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Url
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

object VipindiProvider : Provider {

    override val name = "Vipindi Kenya"
    override val baseUrl = "https://vipindi.co.ke"
    override val language = "en"
    override val logo = "https://vipindi.co.ke/images/logo/logo.jpeg"

    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    private val gson = Gson()

    private val client = OkHttpClient.Builder()
        .readTimeout(30, TimeUnit.SECONDS)
        .connectTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request().newBuilder()
                .header("User-Agent", USER_AGENT)
                .header("Referer", "$baseUrl/")
                .build()
            chain.proceed(request)
        }
        .dns(DnsResolver.doh)
        .build()

    private interface VipindiService {
        @GET
        suspend fun getPage(@Url url: String): Document
    }

    private val service = Retrofit.Builder()
        .baseUrl("$baseUrl/")
        .addConverterFactory(JsoupConverterFactory.create())
        .client(client)
        .build()
        .create(VipindiService::class.java)

    private data class VipindiVideoItem(
        val id: Long? = null,
        val videoid: Long? = null,
        val program_id: Long? = null,
        val title: String? = null,
        val description: String? = null,
        val season_number: Int? = null,
        val episode_number: Long? = null,
        val thumbnail_url: String? = null,
        val hls_url: String? = null,
        val mp4_url: String? = null,
        val duration_seconds: Int? = null,
        val duration_formatted: String? = null
    )

    override suspend fun getHome(): List<Category> {
        val document = service.getPage("$baseUrl/shows.php")
        val categories = mutableListOf<Category>()

        // 1. Parse shows/movies grid from shows.php
        val showItems = parseCards(document)
        if (showItems.isNotEmpty()) {
            categories.add(Category(Category.FEATURED, showItems.take(5)))
            categories.add(Category("Trending & Featured", showItems))
        }

        // 2. Fetch live.php for Live TV category
        try {
            val liveDocument = service.getPage("$baseUrl/live.php")
            val liveItems = parseCards(liveDocument)
            if (liveItems.isNotEmpty()) {
                categories.add(Category("Live TV Channels", liveItems))
            }
        } catch (_: Exception) {
        }

        return categories
    }

    override suspend fun search(query: String, page: Int, filters: SearchFilters?): List<AppAdapter.Item> {
        val document = service.getPage("$baseUrl/shows.php")
        val allShows = parseCards(document)

        if (query.isBlank()) {
            return allShows
        }

        return allShows.filter { item ->
            when (item) {
                is Movie -> item.title.contains(query, ignoreCase = true)
                is TvShow -> item.title.contains(query, ignoreCase = true)
                else -> false
            }
        }
    }

    override suspend fun getMovies(page: Int): List<Movie> {
        val document = service.getPage("$baseUrl/shows.php")
        return parseCards(document).filterIsInstance<Movie>()
    }

    override suspend fun getTvShows(page: Int): List<TvShow> {
        val document = service.getPage("$baseUrl/shows.php")
        return parseCards(document).filterIsInstance<TvShow>()
    }

    override suspend fun getMovie(id: String): Movie {
        val detailUrl = getDetailUrl(id)
        val document = service.getPage(detailUrl)
        val (title, type, videos) = extractVipindiMetadata(document)

        val slugDashed = id.replace("_", "-")
        val staticBanner = "https://media-assets.online/images/banner/${slugDashed}_banner.jpg"
        val staticCover = "https://media-assets.online/images/cover/${slugDashed}_cover.jpg"

        val firstVideo = videos.firstOrNull()
        val posterUrl = firstVideo?.thumbnail_url
            ?.takeIf { it.isNotBlank() }
            ?: extractPosterFromHtml(document)
            ?: staticCover

        val bannerUrl = extractBannerFromHtml(document)
            ?: staticBanner

        return Movie(
            id = id,
            title = title.ifBlank { extractTitleFromHtml(document) },
            overview = firstVideo?.description.orEmpty(),
            runtime = firstVideo?.duration_seconds?.div(60),
            poster = posterUrl,
            banner = bannerUrl,
            recommendations = parseCards(document).filterIsInstance<Show>()
        )
    }

    override suspend fun getTvShow(id: String): TvShow {
        val detailUrl = getDetailUrl(id)
        val document = service.getPage(detailUrl)
        val (title, type, videos) = extractVipindiMetadata(document)

        val slugDashed = id.replace("_", "-")
        val staticBanner = "https://media-assets.online/images/banner/${slugDashed}_banner.jpg"
        val staticCover = "https://media-assets.online/images/cover/${slugDashed}_cover.jpg"

        val posterUrl = videos.firstOrNull { !it.thumbnail_url.isNullOrBlank() }?.thumbnail_url
            ?: extractPosterFromHtml(document)
            ?: staticCover

        val bannerUrl = extractBannerFromHtml(document)
            ?: staticBanner

        val seasonsMap = videos.groupBy { it.season_number ?: 1 }
        val seasons = seasonsMap.keys.sorted().map { seasonNum ->
            val seasonVideos = seasonsMap[seasonNum]
            val seasonPoster = seasonVideos?.firstOrNull { !it.thumbnail_url.isNullOrBlank() }?.thumbnail_url
                ?: posterUrl
            Season(
                id = "$id?season=$seasonNum",
                number = seasonNum,
                title = "Season $seasonNum",
                poster = seasonPoster
            )
        }

        return TvShow(
            id = id,
            title = title.ifBlank { extractTitleFromHtml(document) },
            overview = videos.firstOrNull()?.description.orEmpty(),
            poster = posterUrl,
            banner = bannerUrl,
            seasons = seasons,
            recommendations = parseCards(document).filterIsInstance<Show>()
        )
    }

    override suspend fun getEpisodesBySeason(seasonId: String): List<Episode> {
        val slug = seasonId.substringBefore("?season=")
        val targetSeason = seasonId.substringAfter("?season=", "1").toIntOrNull() ?: 1

        val detailUrl = getDetailUrl(slug)
        val document = service.getPage(detailUrl)
        val (_, _, videos) = extractVipindiMetadata(document)

        val seasonVideos = videos.filter { (it.season_number ?: 1) == targetSeason }

        return seasonVideos.mapIndexed { index, item ->
            val streamUrl = item.hls_url.takeIf { !it.isNullOrBlank() } ?: item.mp4_url.orEmpty()
            val epNum = if (item.episode_number != null && item.episode_number > 0) {
                item.episode_number.toInt()
            } else {
                index + 1
            }

            Episode(
                id = if (streamUrl.isNotBlank()) streamUrl else (item.videoid?.toString() ?: "$slug-$epNum"),
                number = epNum,
                title = item.title ?: "Episode $epNum",
                poster = item.thumbnail_url,
                overview = item.description
            )
        }
    }

    override suspend fun getGenre(id: String, page: Int): Genre {
        return Genre(id = id, name = id)
    }

    override suspend fun getPeople(id: String, page: Int): People {
        return People(id = id, name = id)
    }

    override suspend fun getServers(id: String, videoType: Video.Type): List<Video.Server> {
        val streamUrl = when {
            id.startsWith("http://") || id.startsWith("https://") -> id
            else -> {
                // Fetch detail page and extract first stream URL
                val detailUrl = getDetailUrl(id)
                val document = service.getPage(detailUrl)
                val (_, _, videos) = extractVipindiMetadata(document)
                videos.firstOrNull()?.let { v ->
                    v.hls_url.takeIf { !it.isNullOrBlank() } ?: v.mp4_url.orEmpty()
                }.orEmpty()
            }
        }

        if (streamUrl.isBlank()) {
            return emptyList()
        }

        return listOf(
            Video.Server(
                id = streamUrl,
                name = "Vipindi Server",
                src = streamUrl
            )
        )
    }

    override suspend fun getVideo(server: Video.Server): Video {
        return Video(
            source = server.src,
            subtitles = emptyList()
        )
    }

    // --- Helpers ---

    private fun getDetailUrl(idOrSlug: String): String {
        return when {
            idOrSlug.startsWith("http://") || idOrSlug.startsWith("https://") -> idOrSlug
            idOrSlug.startsWith("soaps/video_player/") -> "$baseUrl/$idOrSlug"
            idOrSlug.startsWith("/") -> "$baseUrl$idOrSlug"
            else -> "$baseUrl/soaps/video_player/$idOrSlug"
        }
    }

    private fun parseCards(document: Document): List<AppAdapter.Item> {
        val items = mutableListOf<AppAdapter.Item>()
        val cardElements = document.select("a[href*='/soaps/video_player/']")

        for (el in cardElements) {
            val href = el.attr("href")
            val slug = href.substringAfter("/soaps/video_player/").trimEnd('/')
            if (slug.isBlank()) continue

            val titleEl = el.selectFirst("h3, h4, .title, [class*='title']")
            val title = titleEl?.text()?.trim()
                ?: el.text().replace("\n", " ").trim().takeIf { it.isNotBlank() }
                ?: slug.replace("_", " ").replace("-", " ").replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }

            val imgEl = el.selectFirst("img")
            val rawPoster = imgEl?.attr("src")?.takeIf { it.isNotBlank() }
                ?: imgEl?.attr("data-src")?.takeIf { it.isNotBlank() }

            val slugDashed = slug.replace("_", "-")
            val fullPoster = when {
                rawPoster.isNullOrBlank() -> "https://media-assets.online/images/cover/${slugDashed}_cover.jpg"
                rawPoster.startsWith("/") -> "$baseUrl$rawPoster"
                else -> rawPoster
            }
            val banner = fullPoster

            // Determine if movie or TV show based on URL or title
            if (slug.contains("movie") || title.contains("movie", ignoreCase = true)) {
                items.add(
                    Movie(
                        id = slug,
                        title = title,
                        poster = fullPoster,
                        banner = banner
                    )
                )
            } else {
                items.add(
                    TvShow(
                        id = slug,
                        title = title,
                        poster = fullPoster,
                        banner = banner
                    )
                )
            }
        }

        return items.distinctBy {
            when (it) {
                is Movie -> it.id
                is TvShow -> it.id
                else -> ""
            }
        }
    }

    private fun extractVipindiMetadata(document: Document): Triple<String, String, List<VipindiVideoItem>> {
        val html = document.html()

        val titleMatch = Pattern.compile("title\\s*:\\s*[\"']([^\"']+)[\"']").matcher(html)
        val title = if (titleMatch.find()) titleMatch.group(1) ?: "" else ""

        val typeMatch = Pattern.compile("programType\\s*:\\s*[\"']([^\"']+)[\"']").matcher(html)
        val type = if (typeMatch.find()) typeMatch.group(1) ?: "" else ""

        val videosPattern = Pattern.compile("initialVideos\\s*:\\s*(\\[.*?\\])\\s*\\}\\s*;", Pattern.DOTALL)
        val videosMatcher = videosPattern.matcher(html)

        val videos = if (videosMatcher.find()) {
            val jsonStr = videosMatcher.group(1) ?: "[]"
            try {
                val listType = object : TypeToken<List<VipindiVideoItem>>() {}.type
                gson.fromJson<List<VipindiVideoItem>>(jsonStr, listType) ?: emptyList()
            } catch (_: Exception) {
                emptyList()
            }
        } else {
            emptyList()
        }

        return Triple(title, type, videos)
    }

    private fun extractTitleFromHtml(document: Document): String {
        return document.selectFirst("h1, h2, title")?.text()?.trim() ?: "Vipindi Title"
    }

    private fun extractPosterFromHtml(document: Document): String? {
        val img = document.selectFirst(".poster img, img[src*='banner'], img[src*='cover']")
        return img?.attr("src")
    }

    private fun extractBannerFromHtml(document: Document): String? {
        val img = document.selectFirst(".banner img, img[src*='banner']")
        return img?.attr("src")
    }
}
