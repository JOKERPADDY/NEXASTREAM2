package com.nexastream.app.providers

import com.google.gson.annotations.SerializedName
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
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import java.util.concurrent.TimeUnit

object KingstoneProvider : Provider {

    override val name = "Kingstone Movies"
    override val baseUrl = "https://kingstonemovies.org/api/v1"
    override val language = "en"
    override val logo = "https://media.kingstonemovies.org/media/videoImage/1000325217.webp"

    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    private val client = OkHttpClient.Builder()
        .readTimeout(30, TimeUnit.SECONDS)
        .connectTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request().newBuilder()
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .build()
            chain.proceed(request)
        }
        .dns(DnsResolver.doh)
        .build()

    // API Data Transfer Objects
    private data class KingstoneMovie(
        @SerializedName("vidId") val vidId: Int?,
        @SerializedName("id") val id: Int?,
        @SerializedName("title") val title: String?,
        @SerializedName("image") val image: String?,
        @SerializedName("video_dj") val videoDj: String?,
        @SerializedName("typs") val typs: String?,
        @SerializedName("synopsis") val synopsis: String?,
        @SerializedName("season") val season: String?
    ) {
        fun getValidId(): Int? = vidId ?: id

        fun toMovie(): Movie? {
            val validId = getValidId() ?: return null
            val itemTitle = title ?: "Untitled"
            val dj = videoDj?.trim().orEmpty()
            val fullTitle = if (dj.isNotBlank()) "$itemTitle ($dj)" else itemTitle

            return Movie(
                id = "$validId",
                title = fullTitle,
                poster = image.orEmpty(),
                banner = image.orEmpty(),
                overview = synopsis.orEmpty(),
                directors = if (dj.isNotBlank()) listOf(People(id = dj, name = dj, image = "")) else emptyList()
            )
        }

        fun toTvShow(): TvShow? {
            val validId = getValidId() ?: return null
            val itemTitle = title ?: "Untitled"
            val dj = videoDj?.trim().orEmpty()
            val fullTitle = if (dj.isNotBlank()) "$itemTitle ($dj)" else itemTitle

            return TvShow(
                id = "$validId",
                title = fullTitle,
                poster = image.orEmpty(),
                banner = image.orEmpty(),
                overview = synopsis.orEmpty(),
                directors = if (dj.isNotBlank()) listOf(People(id = dj, name = dj, image = "")) else emptyList()
            )
        }

        fun toAppItem(forcedType: String? = null): AppAdapter.Item? {
            val typeToUse = forcedType ?: typs
            return if (typeToUse.equals("series", ignoreCase = true) || isSeriesTitle(title)) {
                toTvShow()
            } else {
                toMovie()
            }
        }

        private fun isSeriesTitle(title: String?): Boolean {
            if (title.isNullOrBlank()) return false
            val t = title.lowercase()
            return t.contains("season") || t.contains("s0") || t.contains("s1") ||
                    t.contains("s2") || t.contains("s3") || t.contains("ep") ||
                    t.contains("part") || t.contains("series") || t.contains("cleaning lady") ||
                    t.contains("polygamist")
        }
    }

    private data class KingstoneMovieResponse(
        @SerializedName("count") val count: Int?,
        @SerializedName("next") val next: String?,
        @SerializedName("previous") val previous: String?,
        @SerializedName("results") val results: List<KingstoneMovie>?
    )

    private data class KingstoneCategoryItem(
        @SerializedName("cartId") val cartId: Int?,
        @SerializedName("cartName") val cartName: String?,
        @SerializedName("video_details") val videoDetails: List<KingstoneMovie>?
    )

    private data class KingstoneCategoryResponse(
        @SerializedName("count") val count: Int?,
        @SerializedName("results") val results: List<KingstoneCategoryItem>?
    )

    private data class RelatedVideoItem(
        @SerializedName("videoId") val videoId: Int?,
        @SerializedName("name") val name: String?,
        @SerializedName("video") val videoUrl: String?,
        @SerializedName("quality") val quality: String?,
        @SerializedName("price") val price: Double?
    )

    private data class KingstonePlayingVideoResponse(
        @SerializedName("vidId") val vidId: Int?,
        @SerializedName("title") val title: String?,
        @SerializedName("image") val image: String?,
        @SerializedName("synopsis") val synopsis: String?,
        @SerializedName("typs") val typs: String?,
        @SerializedName("related_video") val relatedVideo: List<RelatedVideoItem>?
    )

    private interface KingstoneService {
        @GET("videos/category_det")
        suspend fun getHomeCategories(): KingstoneCategoryResponse

        @GET("videos/detail_video_img/")
        suspend fun getMovies(
            @Query("page") page: Int = 1,
            @Query("page_size") pageSize: Int = 20,
            @Query("search") search: String? = null,
            @Query("typs") typs: String? = null,
            @Query("ordering") ordering: String? = null
        ): KingstoneMovieResponse

        @GET("videos/video_combined/{vidId}")
        suspend fun getVideoCombined(
            @Path("vidId") vidId: Int
        ): KingstonePlayingVideoResponse
    }

    private val service: KingstoneService by lazy {
        Retrofit.Builder()
            .baseUrl("$baseUrl/")
            .addConverterFactory(GsonConverterFactory.create())
            .client(client)
            .build()
            .create(KingstoneService::class.java)
    }

    override suspend fun getHome(): List<Category> {
        val categories = mutableListOf<Category>()

        val latestMovies = runCatching {
            service.getMovies(page = 1, pageSize = 20, typs = "movies", ordering = "-date_uploaded").results?.mapNotNull { it.toMovie() }
        }.getOrNull().orEmpty()

        val popularSeries = runCatching {
            service.getMovies(page = 1, pageSize = 20, typs = "series").results?.mapNotNull { it.toTvShow() }
        }.getOrNull().orEmpty()

        val trendingMovies = runCatching {
            service.getMovies(page = 2, pageSize = 20, typs = "movies").results?.mapNotNull { it.toMovie() }
        }.getOrNull().orEmpty()

        // 1. Creative Hero Banner Carousel (combining top Movies & Series)
        val heroItems = (latestMovies.take(3) + popularSeries.take(3)).shuffled()
        if (heroItems.isNotEmpty()) {
            categories.add(Category("Featured Banner", heroItems))
        }

        // 2. New Releases Category Row (Movies)
        if (latestMovies.isNotEmpty()) {
            categories.add(Category("New Releases", latestMovies))
        }

        // 3. Popular Series Category Row (TV Shows)
        if (popularSeries.isNotEmpty()) {
            categories.add(Category("Popular Series", popularSeries))
        }

        // 4. Trending Now Category Row (Movies)
        if (trendingMovies.isNotEmpty()) {
            categories.add(Category("Trending Now", trendingMovies))
        }

        // 5. API Genre/Category Rows
        runCatching {
            val homeCatResponse = service.getHomeCategories()
            homeCatResponse.results?.forEach { cat ->
                val name = cat.cartName?.trim()?.uppercase() ?: "CATEGORIES"
                val shows = cat.videoDetails?.mapNotNull { it.toAppItem() as? Show } ?: emptyList()
                if (shows.isNotEmpty()) {
                    categories.add(Category(name, shows))
                }
            }
        }

        return categories
    }

    override suspend fun search(query: String, page: Int, filters: SearchFilters?): List<AppAdapter.Item> {
        if (query.isBlank()) {
            return getMovies(page)
        }

        val response = service.getMovies(page = page, pageSize = 20, search = query)
        return response.results?.mapNotNull { it.toAppItem() } ?: emptyList()
    }

    override suspend fun getMovies(page: Int): List<Movie> {
        val response = service.getMovies(page = page, pageSize = 20, typs = "movies")
        return response.results?.mapNotNull { it.toMovie() } ?: emptyList()
    }

    override suspend fun getTvShows(page: Int): List<TvShow> {
        val response = service.getMovies(page = page, pageSize = 20, typs = "series")
        return response.results?.mapNotNull { it.toTvShow() } ?: emptyList()
    }

    override suspend fun getMovie(id: String): Movie {
        val vidId = id.substringBefore("#").toIntOrNull() ?: 0
        val combined = service.getVideoCombined(vidId)
        val poster = combined.image.orEmpty()
        val title = combined.title ?: "Movie"
        val streamUrl = combined.relatedVideo?.firstOrNull { !it.videoUrl.isNullOrBlank() }?.videoUrl.orEmpty()

        return Movie(
            id = if (streamUrl.isNotBlank()) "$vidId#$streamUrl" else "$vidId",
            title = title,
            poster = poster,
            banner = poster,
            overview = combined.synopsis.orEmpty()
        )
    }

    override suspend fun getTvShow(id: String): TvShow {
        val vidId = id.substringBefore("#").toIntOrNull() ?: 0
        val combined = service.getVideoCombined(vidId)
        val poster = combined.image.orEmpty()
        val title = combined.title ?: "Series"

        val episodes = combined.relatedVideo?.mapIndexedNotNull { index, item ->
            val vUrl = item.videoUrl
            if (vUrl.isNullOrBlank()) null
            else {
                Episode(
                    id = "$vidId#${item.videoId ?: index}#$vUrl",
                    title = item.name ?: "Part ${index + 1}",
                    number = index + 1,
                    poster = poster
                )
            }
        } ?: emptyList()

        val season = Season(
            id = "$vidId",
            number = 1,
            title = "Episodes",
            poster = poster,
            episodes = episodes
        )

        return TvShow(
            id = "$vidId",
            title = title,
            poster = poster,
            banner = poster,
            overview = combined.synopsis.orEmpty(),
            seasons = listOf(season)
        )
    }

    override suspend fun getEpisodesBySeason(seasonId: String): List<Episode> {
        return getTvShow(seasonId).seasons.firstOrNull()?.episodes ?: emptyList()
    }

    override suspend fun getServers(id: String, videoType: Video.Type): List<Video.Server> {
        if (id.contains("#")) {
            val parts = id.split("#")
            val url = parts.last()
            if (url.startsWith("http://") || url.startsWith("https://")) {
                return listOf(
                    Video.Server(
                        id = url,
                        name = "Kingstone Fast Server"
                    )
                )
            }
        }

        val vidId = id.toIntOrNull() ?: return emptyList()
        val combined = service.getVideoCombined(vidId)
        val servers = mutableListOf<Video.Server>()
        combined.relatedVideo?.forEachIndexed { index, item ->
            val vUrl = item.videoUrl
            if (!vUrl.isNullOrBlank()) {
                val serverName = item.name ?: "Server ${index + 1}"
                servers.add(
                    Video.Server(
                        id = vUrl,
                        name = serverName
                    )
                )
            }
        }
        return servers
    }

    override suspend fun getVideo(server: Video.Server): Video {
        return Video(
            source = server.id
        )
    }

    override suspend fun getGenre(id: String, page: Int): Genre {
        val movies = getMovies(page)
        return Genre(id = id, name = id.replaceFirstChar { it.uppercase() }, shows = movies)
    }

    override suspend fun getPeople(id: String, page: Int): People = throw Exception("Not supported")
}
