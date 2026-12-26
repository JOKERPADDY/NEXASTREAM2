package com.nexastream.app.providers

import android.util.Log
import com.nexastream.app.adapters.AppAdapter
import com.nexastream.app.extractors.Extractor
import com.nexastream.app.extractors.PrimeSrcExtractor
import com.nexastream.app.extractors.TwoEmbedExtractor
import com.nexastream.app.extractors.VidLinkExtractor
import com.nexastream.app.extractors.VidflixExtractor
import com.nexastream.app.extractors.VidsrcNetExtractor
import com.nexastream.app.extractors.VidsrcRuExtractor
import com.nexastream.app.extractors.VidsrcToExtractor
import com.nexastream.app.extractors.VixSrcExtractor
import com.nexastream.app.utils.TmdbUtils
import com.nexastream.app.utils.ParentalControlUtils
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
import com.nexastream.app.providers.streams.StreamsApi
import com.nexastream.app.providers.streams.StreamsSeasonRes
import com.nexastream.app.providers.streams.StreamsStream
import com.nexastream.app.providers.streams.StreamsSubject
import com.nexastream.app.providers.TmdbProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class StreamsShortEpisodePlayback(
    val url: String,
    val mimeType: String,
    val requestHeaders: Map<String, String>
)

object StreamsProvider : Provider, VersionedHomeCache {

    override val baseUrl = "https://movie-box-sepia-six.vercel.app"
    override val name = "STREAMS"
    override val logo = "https://themoviebox.xyz/favicon.ico"
    override val language = "en"
    override val homeCacheVersion = "tmdb-hybrid-v1"

    private val api: StreamsApi by lazy { StreamsApi.create() }
    private val tmdbCatalogProvider: TmdbProvider by lazy { TmdbProvider("en") }
    private val subjectCache = ConcurrentHashMap<String, StreamsSubject>()
    private val catalogSubjectCache = ConcurrentHashMap<String, List<StreamsSubject>>()
    private const val CATALOG_READ_TIMEOUT_MS = 18_000L
    private data class SearchCategory(
        val name: String,
        val query: String,
        val subjectType: Int? = null,
        val requiredTitle: String? = null
    )

    private val searchCategories = mapOf(
        "streams_cartoon_movies" to SearchCategory("Cartoon Movies", "cartoon movies", subjectType = 1),
        "streams_cartoon_series" to SearchCategory("Cartoon Series", "cartoon series", subjectType = 2),
        "streams_pixar" to SearchCategory("Pixar Studio", "Pixar"),
        "streams_dreamworks" to SearchCategory("DreamWorks Studio", "DreamWorks"),
        "streams_illumination" to SearchCategory("Illumination Studio", "Illumination"),
        "streams_kung_fu_panda" to SearchCategory("Kung Fu Panda", "Kung Fu Panda", requiredTitle = "Kung Fu Panda"),
        "streams_cars" to SearchCategory("Cars", "Cars", requiredTitle = "Cars"),
        "streams_frozen" to SearchCategory("Frozen", "Frozen", requiredTitle = "Frozen"),
        "streams_minions" to SearchCategory("Minions", "Minions", requiredTitle = "Minions"),
        "streams_anime_movies" to SearchCategory("Anime Movies", "anime movies", subjectType = 1),
        "streams_japanese_anime" to SearchCategory("Japanese Anime", "Japanese anime"),
        "streams_western_anime" to SearchCategory("Western Anime", "western anime"),
        "streams_dragon_ball" to SearchCategory("Dragon Ball", "Dragon Ball", requiredTitle = "Dragon Ball"),
        "streams_naruto" to SearchCategory("Naruto", "Naruto", requiredTitle = "Naruto"),
        "streams_one_piece" to SearchCategory("One Piece", "One Piece", requiredTitle = "One Piece")
    )

    fun viewAllRoute(categoryName: String): Pair<String, String> {
        val name = categoryName.trim()
        val normalized = name.lowercase(Locale.US)
        val searchCategory = searchCategories.entries.firstOrNull {
            it.value.name.equals(name, ignoreCase = true)
        }

        return when {
            normalized in setOf("live sports", "live sports (cdn)", "sports") ->
                "cdn_sports" to "Live Sports"
            normalized in setOf("livestream", "cdn live channels", "live channels") ->
                "cdn_all_channels" to "CDN Live TV"
            normalized in setOf("upcoming matches", "upcoming sports", "daily agenda", "upcoming & recent") ->
                "upcoming_matches" to "Upcoming Matches"
            normalized == "trending today" ->
                "streams_trending_today" to name
            normalized in setOf("kenyan series & movies", "kenyan movies & series", "kenyan series", "kenyan movies") ->
                "streams_kenyan_content" to name
            searchCategory != null -> searchCategory.key to name
            normalized in setOf("streams kids", "kids", "kids & family", "kids banner", "cartoon", "family") ->
                "streams_kids" to name
            normalized.startsWith("kids:") -> "streams_kids" to "Kids"
            normalized in setOf("movies banner", "popular movie", "popular movies", "all movies", "top movies", "latest movies") ->
                "streams_catalog_movies" to name
            normalized in setOf("series banner", "popular series", "popular tv shows", "all tv shows", "top tv shows") ->
                "streams_catalog_series" to name
            normalized in setOf("anime banner", "anime", "anime universe", "streams anime") ->
                "streams_anime" to name
            normalized.startsWith("anime:") -> "streams_anime" to "Anime"
            else -> "streams_category:$name" to name
        }
    }

    private val kenyanMediaExclusions = listOf(
        "music", "song", "soundtrack", "album", "concert", "remix", "mixtape",
        "playlist", "dj ", "official video", "music video", "video mix", "hits mix",
        "throwback", "radio", "instrumental", "lyrics", "lyric", "lirik", "terjemahan",
        "dancehall", "afrobeats", "hip hop", "hiphop", "drill", "gospel", "rnb", "r&b", "mix",
        "bongo", "skiza", "visualiser", "visualizer", "mash", "dance video", "cover",
        "ft.", "feat.", "vlog", "podcast", "interview", "tiktok", "short", "skit",
        "prank", "viral", "update", "funny", "audio", "full video", "whatsapp",
        "nursery rhymes", "math", "singing", "pop", "k-pop"
    )

    override suspend fun getHome(): List<Category> =
        loadHome(tvStartupOptimized = false) {}

    suspend fun getHomeProgressive(
        onProgress: suspend (List<Category>) -> Unit
    ): List<Category> {
        val backendCategories = try {
            loadHome(tvStartupOptimized = true, onProgress = onProgress)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w("StreamsProvider", "Backend loadHome failed; trying hybrid fallback", e)
            emptyList()
        }

        return if (backendCategories.any { category -> category.list.any { it is Movie || (it is TvShow && !isLiveHomeChannel(it)) } }) {
            backendCategories
        } else {
            Log.w("StreamsProvider", "Backend home returned no movies/series; falling back to hybrid TMDb catalog")
            loadHybridTvHome(onProgress)
        }
    }

    private fun isLiveHomeChannel(show: TvShow): Boolean =
        show.quality.equals("LIVE", ignoreCase = true) ||
            show.id.startsWith("cdn:", ignoreCase = true) ||
            show.id.startsWith("localiptv:", ignoreCase = true) ||
            show.id.startsWith("iptv:", ignoreCase = true) ||
            show.id.startsWith("patricktv:", ignoreCase = true)

    private fun hasHybridCatalogContent(categories: List<Category>): Boolean =
        categories.any { category ->
            category.list.any { item ->
                item is Movie ||
                    (item is TvShow && !isLiveHomeChannel(item) && !item.id.startsWith("ak-cat-", ignoreCase = true))
            }
        }

    private fun routeTmdbHomeItemsToStreams(category: Category): Category = category.copy(
        list = category.list.map { item ->
            when (item) {
                is Movie -> if (item.id.toIntOrNull() != null && item.providerName.isNullOrBlank()) {
                    item.copy().apply { providerName = name }
                } else item
                is TvShow -> if (
                    item.id.toIntOrNull() != null &&
                    item.providerName.isNullOrBlank() &&
                    !isLiveHomeChannel(item)
                ) {
                    item.copy().apply { providerName = name }
                } else item
                else -> item
            }
        }
    )

    private suspend fun loadHybridCatalogFallback(categories: List<Category>): List<Category> = coroutineScope {
        val needsMovies = categories.none { category -> category.list.any { it is Movie } }
        val needsSeries = categories.none { category ->
            category.list.any { item ->
                item is TvShow && !isLiveHomeChannel(item) && !item.id.startsWith("ak-cat-", ignoreCase = true)
            }
        }

        suspend fun tmdbMovies(): List<Movie> = try {
            if (!needsMovies) emptyList()
            else withTimeoutOrNull(4_500L) { tmdbCatalogProvider.getMovies(1) }.orEmpty()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w("StreamsProvider", "TMDb movie home fallback failed", e)
            emptyList()
        }

        suspend fun streamsMovies(): List<Movie> = try {
            if (!needsMovies) emptyList()
            else withTimeoutOrNull(4_500L) {
                loadCatalogSubjects("movies", 1).mapNotNull(::subjectToMovie)
            }.orEmpty()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w("StreamsProvider", "STREAMS movie home fallback failed", e)
            emptyList()
        }

        suspend fun tmdbSeries(): List<TvShow> = try {
            if (!needsSeries) emptyList()
            else withTimeoutOrNull(4_500L) { tmdbCatalogProvider.getTvShows(1) }.orEmpty()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w("StreamsProvider", "TMDb series home fallback failed", e)
            emptyList()
        }

        suspend fun streamsSeries(): List<TvShow> = try {
            if (!needsSeries) emptyList()
            else withTimeoutOrNull(4_500L) {
                loadCatalogSubjects("series", 1)
                    .filterNot { it.isShortSeries() }
                    .mapNotNull(::subjectToTvShow)
            }.orEmpty()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w("StreamsProvider", "STREAMS series home fallback failed", e)
            emptyList()
        }

        val tmdbMoviesDeferred = async { tmdbMovies() }
        val streamsMoviesDeferred = async { streamsMovies() }
        val tmdbSeriesDeferred = async { tmdbSeries() }
        val streamsSeriesDeferred = async { streamsSeries() }
        val movies = tmdbMoviesDeferred.await().ifEmpty { streamsMoviesDeferred.await() }.distinctBy { it.id }
        val series = tmdbSeriesDeferred.await().ifEmpty { streamsSeriesDeferred.await() }.distinctBy { it.id }
        val result = categories.toMutableList()

        if (movies.isNotEmpty()) {
            val routedMovies = movies.map { movie -> movie.copy().apply { providerName = name } }
            result.add(Category("Popular Movies", routedMovies))
        }
        if (series.isNotEmpty()) {
            val routedSeries = series.map { show -> show.copy().apply { providerName = name } }
            if (result.none { it.name.equals("Series Banner", ignoreCase = true) }) {
                result.add(0, Category("Series Banner", routedSeries.take(10)))
            }
            result.add(Category("Popular TV Shows", routedSeries))
        }
        result
    }

    private suspend fun loadHybridTvHome(
        onProgress: suspend (List<Category>) -> Unit
    ): List<Category> {
        var latestCategories = emptyList<Category>()
        var fallbackAttempted = false

        suspend fun publishSnapshot(source: List<Category>) {
            var snapshot = source
                .map(::routeTmdbHomeItemsToStreams)
                .filter { it.list.isNotEmpty() }
            if (!fallbackAttempted && !hasHybridCatalogContent(snapshot)) {
                fallbackAttempted = true
                snapshot = loadHybridCatalogFallback(snapshot)
            }

            val filtered = ParentalControlUtils.filterCategories(snapshot)
            if (!hasHybridCatalogContent(filtered)) return
            latestCategories = filtered
            onProgress(filtered.map { category -> category.copy(list = category.list.toList()) })
        }

        try {
            val fullCategories = NexaHomeProvider.getHomeProgressive(
                onPhase0 = { publishSnapshot(it) },
                onPhase1 = { publishSnapshot(it) },
                onPhase2 = { publishSnapshot(it) },
            )
            if (fullCategories.isNotEmpty()) publishSnapshot(fullCategories)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w("StreamsProvider", "TMDb home provider failed; keeping the latest hybrid rows", e)
        }

        if (!hasHybridCatalogContent(latestCategories) && !fallbackAttempted) {
            fallbackAttempted = true
            publishSnapshot(loadHybridCatalogFallback(latestCategories))
        }
        return latestCategories
    }

    private suspend fun loadHome(
        tvStartupOptimized: Boolean,
        onProgress: suspend (List<Category>) -> Unit
    ): List<Category> = try {
        val categories = mutableListOf<Category>()
        val homeRes = try {
            if (tvStartupOptimized) {
                withTimeoutOrNull(6_000) { api.getHome() }
            } else {
                api.getHome()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            if (!tvStartupOptimized) throw e
            Log.w("StreamsProvider", "Home endpoint failed; trying TV catalog fallback", e)
            null
        }
        homeRes?.operatingList.orEmpty().forEach { section ->
            val sectionTitle = section.title.orEmpty()
            if (ParentalControlUtils.isParentalControlOrFamilyActive() && ParentalControlUtils.isMatureText(sectionTitle)) {
                return@forEach
            }
            val subjects = if (sectionTitle.contains("kenya", ignoreCase = true)) {
                getKenyanSubjects(1)
            } else if (section.type == "BANNER") {
                section.banner?.items.orEmpty().mapNotNull { it.subject }
            } else {
                section.subjects.orEmpty()
            }
            subjects.forEach(::cacheSubject)
            if (tvStartupOptimized && sectionTitle.contains("kids", ignoreCase = true)) {
                seedCatalogSubjects("kids", subjects.filterNot { it.isShortSeries() })
            }
            if (tvStartupOptimized && sectionTitle.contains("anime", ignoreCase = true)) {
                seedCatalogSubjects("anime", subjects.filterNot { it.isShortSeries() })
            }
            if (tvStartupOptimized && (
                    sectionTitle.contains("short", ignoreCase = true) ||
                        sectionTitle.contains("kids", ignoreCase = true) ||
                        sectionTitle.contains("anime", ignoreCase = true)
                    )) return@forEach
            val visibleSubjects = if (tvStartupOptimized) {
                subjects.filterNot { it.isShortSeries() }
            } else {
                subjects
            }
            val cleanedSubjects = visibleSubjects.filter { subject ->
                val t = subject.title.orEmpty().lowercase(Locale.US)
                val g = subject.genre.orEmpty().lowercase(Locale.US)
                val combined = "$t $g"
                if (sectionTitle.contains("kenya", ignoreCase = true)) {
                    isVerifiedKenyanTitle(subject)
                } else {
                    !kenyanMediaExclusions.any { combined.contains(it) }
                }
            }
            val items = cleanedSubjects.mapNotNull { subject ->
                cacheSubject(subject)
                subjectToAppItem(subject)
            }
            if (items.isNotEmpty()) {
                val name = when {
                    section.type == "BANNER" -> Category.FEATURED
                    section.title.isNullOrBlank() -> Category.FEATURED
                    else -> section.title
                }
                categories += Category(name, items)
            }
        }

        if (categories.none { it.name.equals("Trending Today", ignoreCase = true) }) {
            val trendingItems = categories
                .filter { it.name.contains("popular", ignoreCase = true) || it.name.contains("trending", ignoreCase = true) }
                .flatMap { it.list }
                .filter { it is Movie || it is TvShow }
                .distinctBy { item ->
                    when (item) {
                        is Movie -> "movie:${item.id}"
                        is TvShow -> "series:${item.id}"
                        else -> item.hashCode().toString()
                    }
                }
            if (trendingItems.isNotEmpty()) {
                categories += Category("Trending Today", trendingItems)
            }
        }

        if (categories.none { it.name == Category.FEATURED || it.name.endsWith("Banner", ignoreCase = true) }) {
            categories.firstOrNull()?.let { first ->
                if (first.list.isNotEmpty()) {
                    categories.add(0, Category(Category.FEATURED, first.list.take(10)))
                }
            }
        }

        val allItems = categories.flatMap { it.list }
        val movies = allItems.filterIsInstance<Movie>()
        val series = allItems.filterIsInstance<TvShow>()

        if (categories.none { it.name == "Series Banner" } && series.isNotEmpty()) {
            categories.add(0, Category("Series Banner", series.take(10)))
        }

        suspend fun publishTvProgress() {
            if (categories.isNotEmpty()) {
                val filtered = ParentalControlUtils.filterCategories(categories)
                if (filtered.isNotEmpty()) {
                    onProgress(filtered.map { category -> category.copy(list = category.list.toList()) })
                }
            }
        }

        // The home endpoint can time out while the live channel service is still available.
        // In that case, fetch the standard catalogs so a TV home never degrades to live cards only.
        if (tvStartupOptimized && categories.none { category ->
                category.list.any { item -> item is Movie || item is TvShow }
            }) {
            val catalogFallback = withTimeoutOrNull(4_500L) {
                coroutineScope {
                    val moviesDeferred = async { loadCatalogSubjects("movies", 1) }
                    val seriesDeferred = async { loadCatalogSubjects("series", 1) }
                    moviesDeferred.await() to seriesDeferred.await()
                }
            }
            val fallbackMovies = catalogFallback?.first.orEmpty().mapNotNull { subject ->
                cacheSubject(subject)
                subjectToAppItem(subject) as? Movie
            }.distinctBy { it.id }
            val fallbackSeries = catalogFallback?.second.orEmpty()
                .filterNot { it.isShortSeries() }
                .mapNotNull { subject ->
                    cacheSubject(subject)
                    subjectToAppItem(subject) as? TvShow
                }
                .distinctBy { it.id }

            if (fallbackMovies.isNotEmpty()) {
                categories.add(Category("Movies", fallbackMovies))
            }
            if (fallbackSeries.isNotEmpty()) {
                categories.add(0, Category("Series Banner", fallbackSeries.take(10)))
                categories.add(Category("Series", fallbackSeries))
            }
        }

        // Show the main home response before waiting on supplementary catalogs.
        publishTvProgress()

        suspend fun addCatalogSectionRows(
            prefix: String,
            catalog: String,
            fallbackQuery: String,
            primarySection: String
        ) {
            try {
                val response = if (tvStartupOptimized) {
                    withTimeoutOrNull(3_500) { api.getCatalog(catalog, 1) }
                } else {
                    api.getCatalog(catalog, 1)
                }
                val sections = response?.sections.orEmpty()
                val rows = sections.mapNotNull { section ->
                    val subjects = section.subjects.orEmpty()
                    val items = subjects.mapNotNull { subject ->
                        cacheSubject(subject)
                        subjectToAppItem(subject)
                    }
                    if (items.isEmpty()) null else {
                        val sectionTitle = section.title.orEmpty()
                        val rowName = if (sectionTitle.equals(primarySection, ignoreCase = true)) {
                            prefix
                        } else {
                            "$prefix: $sectionTitle"
                        }
                        rowName to items
                    }
                }
                if (rows.isNotEmpty()) {
                    rows.forEach { (rowName, items) ->
                        if (categories.none { it.name.equals(rowName, ignoreCase = true) }) {
                            categories += Category(rowName, items)
                        }
                    }
                    return
                }

                val fallbackItems = if (tvStartupOptimized) {
                    withTimeoutOrNull(3_000) { api.search(fallbackQuery, 1).items.orEmpty() }.orEmpty()
                } else {
                    api.search(fallbackQuery, 1).items.orEmpty()
                }
                val items = fallbackItems.mapNotNull { subject ->
                    cacheSubject(subject)
                    subjectToAppItem(subject)
                }
                if (items.isNotEmpty() && categories.none { it.name.equals(prefix, ignoreCase = true) }) {
                    categories += Category(prefix, items)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.w("StreamsProvider", "Could not load $prefix catalog rows", e)
            }
        }

        val (matchRows, liveTvCategories) = coroutineScope {
            val matchRowsDeferred = async {
                try {
                    val rows = if (tvStartupOptimized) {
                        withTimeoutOrNull(3_000) { AkSportsLiveProvider.getHomeMatchRows() }
                    } else {
                        AkSportsLiveProvider.getHomeMatchRows()
                    }
                    rows ?: AkSportsLiveProvider.HomeMatchRows(emptyList(), emptyList())
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    Log.w("StreamsProvider", "Could not load home sports rows", e)
                    AkSportsLiveProvider.HomeMatchRows(emptyList(), emptyList())
                }
            }
            val liveTvDeferred = async {
                try {
                    if (tvStartupOptimized) {
                        withTimeoutOrNull(1_500) { CdnLiveTvProvider.getHomeFast() }.orEmpty()
                    } else {
                        CdnLiveTvProvider.getHomeFast()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    Log.w("StreamsProvider", "Could not load livestream home row", e)
                    emptyList()
                }
            }
            matchRowsDeferred.await() to liveTvDeferred.await()
        }

        val liveSportsMatches = matchRows.live
        val upcomingMatches = matchRows.upcoming
        val combinedSportsMatches = (liveSportsMatches + upcomingMatches).distinctBy { it.id }
        if (categories.none { it.name.equals("Live Sports", ignoreCase = true) } && combinedSportsMatches.isNotEmpty()) {
            categories += Category("Live Sports", combinedSportsMatches)
        }

        val liveTvCategory = liveTvCategories.firstOrNull {
            it.name.equals("Livestream", ignoreCase = true) ||
                it.name.startsWith("Livestream", ignoreCase = true) ||
                it.name.equals("CDN Live Channels", ignoreCase = true) ||
                it.name.equals("Live Channels", ignoreCase = true) ||
                it.name.equals("Live Sports & TV", ignoreCase = true)
        } ?: liveTvCategories
            .filter { it.name.contains("Sports", true) || it.name.contains("News", true) || it.name.contains("Entertainment", true) }
            .take(3)
            .takeIf { it.isNotEmpty() }
            ?.let { matches -> Category("Livestream", matches.flatMap { it.list }) }

        liveTvCategory?.let { category ->
            val priorityOrder = listOf(
                listOf("Sky Sports Premier", "Sky Sport Premier", "Sky Premier", "Premier League"),
                listOf("Nickelodeon", "Nick"),
                listOf("National Geographic", "Nat Geo", "National Graphic"),
                listOf("Sky Sport Mix", "Sky Sports"),
                listOf("NBA TV"),
                listOf("Fox"),
                listOf("ESPN"),
                listOf("Disney Channel", "Disney")
            )
            val sortedChannels = category.list
                .filterNot { item ->
                    val title = (item as? TvShow)?.title.orEmpty()
                    title.contains("Canal Premier", true) || title.contains("Canal Premier League", true)
                }
                .sortedBy { item ->
                    val title = (item as? TvShow)?.title.orEmpty()
                    priorityOrder.indexOfFirst { keys -> keys.any { title.contains(it, true) } }
                        .takeIf { it >= 0 } ?: Int.MAX_VALUE
                }
            if (sortedChannels.isNotEmpty() && categories.none { it.name.equals("Livestream", ignoreCase = true) }) {
                categories += category.copy(name = "Livestream", list = sortedChannels)
            }
        }

        // Publish main home response including Live Sports & Livestream in initial emission
        publishTvProgress()

        // Supplementary catalog work must not hold back the live rows above.
        coroutineScope {
            val kidsRow = async {
                addCatalogSectionRows("Kids", "kids", fallbackQuery = "kids cartoons", primarySection = "All")
            }
            val animeRow = async {
                addCatalogSectionRows("Anime", "anime", fallbackQuery = "anime", primarySection = "All Anime")
            }
            kidsRow.await()
            animeRow.await()
        }
        publishTvProgress()

        val (searchCategoriesOnHome, kenyanContent) = coroutineScope {
            val kenyanDeferred = async {
                try {
                    withTimeoutOrNull(3_000) { getKenyanSubjects(page = 1) }.orEmpty()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    Log.w("StreamsProvider", "Could not load Kenyan home category", e)
                    emptyList()
                }
            }
            val categoriesDeferred = async {
                val selectedHomeCategories = searchCategories.values.take(6)
                selectedHomeCategories.map { category ->
                    async {
                        val items = try {
                            withTimeoutOrNull(2_500) { searchCategoryItems(category, 1) }.orEmpty()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (e: Exception) {
                            Log.w("StreamsProvider", "Could not load ${category.name} home category", e)
                            emptyList()
                        }
                        category to items
                    }
                }.awaitAll()
            }
            categoriesDeferred.await() to kenyanDeferred.await()
        }
        if (kenyanContent.isNotEmpty()) {
            categories += Category(
                "Kenyan Series & Movies",
                kenyanContent.mapNotNull { subject ->
                    cacheSubject(subject)
                    subjectToAppItem(subject)
                }
            )
        }
        searchCategoriesOnHome.forEach { (category, items) ->
            if (categories.none { it.name == category.name } && items.isNotEmpty()) {
                categories += Category(category.name, items)
            }
        }

        ParentalControlUtils.filterCategories(categories)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        Log.e("StreamsProvider", "Error in getHome", e)
        emptyList()
    }

    private suspend fun searchCategoryItems(category: SearchCategory, page: Int): List<AppAdapter.Item> =
        searchCategorySubjects(category, page).mapNotNull { subject ->
            cacheSubject(subject)
            subjectToAppItem(subject)
        }

    private suspend fun searchCategorySubjects(category: SearchCategory, page: Int): List<StreamsSubject> =
        api.search(category.query, page).items.orEmpty().filter { subject ->
            (category.subjectType == null || subject.typeCode == category.subjectType) &&
                (category.requiredTitle == null ||
                    subject.title?.contains(category.requiredTitle, ignoreCase = true) == true)
        }

    private suspend fun getTrendingSubjects(page: Int): List<StreamsSubject> {
        if (page == 1) {
            try {
                val home = api.getHome()
                val trending = home.operatingList.orEmpty()
                    .filter { section ->
                        section.title.orEmpty().contains("popular", ignoreCase = true) ||
                            section.title.orEmpty().contains("trending", ignoreCase = true)
                    }
                    .flatMap { section ->
                        (if (section.type == "BANNER") {
                            section.banner?.items.orEmpty().mapNotNull { it.subject }
                        } else {
                            section.subjects.orEmpty()
                        }).filter { it.typeCode in setOf(1, 2) }
                    }
                    .distinctBy { it.detailPath ?: it.subjectId }
                if (trending.isNotEmpty()) return trending
            } catch (e: Exception) {
                Log.w("StreamsProvider", "Could not load trending subjects from home", e)
            }
        }

        return coroutineScope {
            val movies = async {
                runCatching { api.getCatalog("movies", page).items.orEmpty() }
                    .onFailure { Log.w("StreamsProvider", "Could not load trending movies page $page", it) }
                    .getOrDefault(emptyList())
            }
            val series = async {
                runCatching { api.getCatalog("series", page).items.orEmpty() }
                    .onFailure { Log.w("StreamsProvider", "Could not load trending series page $page", it) }
                    .getOrDefault(emptyList())
            }
            (movies.await() + series.await())
                .filter { it.typeCode in setOf(1, 2) }
                .distinctBy { it.detailPath ?: it.subjectId }
        }
    }

    private val exactKenyanTitles = listOf(
        "mpakani", "country queen", "subterranea", "sudterranea", "crime and justice",
        "mo-faya", "county 49", "untying kantai", "big girl small world", "volume", "volumr",
        "kash money", "jiji", "married at work", "rafiki", "blind love", "soko sonko",
        "endangered species", "a grand little lie", "40 sticks", "mvera", "uradi",
        "supa modo", "a good lie", "disconnect: the wedding planner", "an instant dad",
        "leo", "disconnect", "chaguo", "nairobi half life", "lusala"
    )

    private suspend fun getKenyanSubjects(page: Int): List<StreamsSubject> = coroutineScope {
        val pageSize = 15
        val targetPage = if (page < 1) 1 else page
        val pageTitles = exactKenyanTitles.drop((targetPage - 1) * pageSize).take(pageSize)
        if (pageTitles.isEmpty()) return@coroutineScope emptyList()

        pageTitles.map { query ->
            async {
                try {
                    api.search(query, 1).items.orEmpty()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    Log.w("StreamsProvider", "Kenyan search failed for \"$query\"", e)
                    emptyList()
                }
            }
        }.awaitAll()
            .flatten()
            .filter(::isVerifiedKenyanTitle)
            .distinctBy { it.detailPath ?: it.subjectId ?: it.title }
    }

    private fun isVerifiedKenyanTitle(subject: StreamsSubject): Boolean {
        val title = subject.title.orEmpty().trim().lowercase(Locale.US)
        val genre = subject.genre.orEmpty().lowercase(Locale.US)
        val genres = subject.genres.orEmpty().joinToString(" ").lowercase(Locale.US)
        val searchableText = "$title $genre $genres"

        if (kenyanMediaExclusions.any { searchableText.contains(it) }) return false
        if (genres.contains("music") || genres.contains("pop") || genres.contains("bongo") || genres.contains("nursery")) return false

        val matched = exactKenyanTitles.any { q ->
            val qLower = q.lowercase(Locale.US)
            if (qLower.length <= 4) {
                title == qLower
            } else {
                title == qLower || title.startsWith("$qLower ") || title.startsWith("$qLower:") || title.startsWith("$qLower s")
            }
        }
        return matched
    }

    override suspend fun getMovies(page: Int): List<Movie> = try {
        loadCatalogSubjects("movies", page).mapNotNull { subject ->
            cacheSubject(subject)
            subjectToMovie(subject)
        }
    } catch (e: Exception) {
        Log.w("StreamsProvider", "Using cached home titles after the movie catalog failed", e)
        emptyList()
    }

    override suspend fun getTvShows(page: Int): List<TvShow> = try {
        loadCatalogSubjects("series", page).mapNotNull { subject ->
            cacheSubject(subject)
            subjectToTvShow(subject)
        }
    } catch (e: Exception) {
        Log.w("StreamsProvider", "Using cached home titles after the series catalog failed", e)
        emptyList()
    }

    fun getCachedMovies(): List<Movie> = cachedCatalogSubjects("movies", 1).mapNotNull(::subjectToMovie)

    fun getCachedTvShows(): List<TvShow> = cachedCatalogSubjects("series", 1).mapNotNull { subject ->
        subjectToTvShow(subject)
    }

    suspend fun getShortTvSeries(page: Int = 1): List<TvShow> {
        val shortSubjects = mutableListOf<StreamsSubject>()
        try {
            shortSubjects += api.getBrowse("short_series", page).items.orEmpty()
                .filter { it.isShortSeries() }
        } catch (e: Exception) {
            Log.w("StreamsProvider", "Failed to browse short TV page $page", e)
        }

        if (shortSubjects.isEmpty() && page == 1) {
            try {
                api.getHome().operatingList.orEmpty().forEach { section ->
                    val subjects = if (section.type == "BANNER") {
                        section.banner?.items.orEmpty().mapNotNull { it.subject }
                    } else {
                        section.subjects.orEmpty()
                    }
                    shortSubjects += subjects.filter { it.isShortSeries() }
                }
            } catch (e: Exception) {
                Log.w("StreamsProvider", "Failed to load short TV from home", e)
            }
        }

        if (shortSubjects.isEmpty()) {
            try {
                shortSubjects += api.search("short", page).items.orEmpty()
                    .filter { it.isShortSeries() }
            } catch (e: Exception) {
                Log.w("StreamsProvider", "Failed to search short TV page $page", e)
            }
        }

        return shortSubjects.distinctBy { it.detailPath ?: it.subjectId }.mapNotNull { subject ->
            cacheSubject(subject)
            subjectToTvShow(subject)
        }
    }

    private fun StreamsSubject.isShortSeries(): Boolean =
        subjectType == 7 || kind.equals("short_series", ignoreCase = true)

    suspend fun getShortTvEpisodeCount(id: String): Int? =
        loadDetail(id).second.mapNotNull { it.maxEp }.sum().takeIf { it > 0 }

    suspend fun getShortTvEpisodePlayback(id: String, episode: Int = 1): StreamsShortEpisodePlayback? {
        require(episode >= 1) { "Short TV episode must be positive" }
        val streams = api.getPlayback(id, season = 1, episode = episode).streams.orEmpty()
            .filter { it.vipLocked != true && !it.url.isNullOrBlank() }
        val stream = streams.minWithOrNull(
            compareBy<StreamsStream> { item ->
                when {
                    item.format.equals("mp4", ignoreCase = true) -> 0
                    item.format.orEmpty().contains("hls", ignoreCase = true) ||
                        item.format.orEmpty().contains("m3u8", ignoreCase = true) -> 1
                    else -> 2
                }
            }.thenBy { item ->
                val resolution = Regex("""\d{3,4}""")
                    .find(item.resolutions.orEmpty())
                    ?.value
                    ?.toIntOrNull()
                when {
                    resolution == null -> Int.MAX_VALUE
                    resolution <= 480 -> 480 - resolution
                    else -> 10_000 + resolution
                }
            }
        ) ?: return null
        val url = stream.url?.takeIf(String::isNotBlank) ?: return null

        val format = stream.format.orEmpty()
        val mimeType = when {
            format.contains("dash", ignoreCase = true) -> "application/dash+xml"
            format.contains("hls", ignoreCase = true) || format.contains("m3u8", ignoreCase = true) ->
                "application/x-mpegURL"
            else -> "video/mp4"
        }
        val headers = stream.requestHeaders.orEmpty().toMutableMap().apply {
            putIfAbsent("Referer", "https://themoviebox.xyz/")
            putIfAbsent(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
            )
        }
        return StreamsShortEpisodePlayback(
            url = url,
            mimeType = mimeType,
            requestHeaders = headers
        )
    }

    override suspend fun search(
        query: String,
        page: Int,
        filters: SearchFilters?
    ): List<AppAdapter.Item> = try {
        val results = api.search(query, page).items.orEmpty().mapNotNull { subject ->
            cacheSubject(subject)
            subjectToAppItem(subject)
        }
        val finalResults = if (results.isNotEmpty()) {
            results
        } else {
            MovieBoxProvider.search(query, page, filters)
        }
        ParentalControlUtils.filterItems(finalResults)
    } catch (e: Exception) {
        Log.e("StreamsProvider", "Error in search", e)
        ParentalControlUtils.filterItems(MovieBoxProvider.search(query, page, filters))
    }

    override suspend fun getMovie(id: String): Movie {
        if (id.toIntOrNull() != null) {
            val tmdbMovie = withTimeoutOrNull(8_000L) { tmdbCatalogProvider.getMovie(id) }
                ?: throw IllegalStateException("TMDb could not load movie details for $id")
            return tmdbMovie.apply { providerName = name }
        }

        val subject = loadDetail(id).first ?: return MovieBoxProvider.getMovie(id)
        return subjectToMovie(subject) ?: throw IllegalStateException("STREAMS movie has no usable identifier")
    }

    override suspend fun getTvShow(id: String): TvShow {
        if (id.toIntOrNull() != null) {
            val tmdbShow = withTimeoutOrNull(8_000L) { tmdbCatalogProvider.getTvShow(id) }
                ?: throw IllegalStateException("TMDb could not load series details for $id")
            return tmdbShow.apply { providerName = name }
        }

        val (subject, seasonResources) = loadDetail(id)
        val targetSubject = subject ?: return MovieBoxProvider.getTvShow(id)
        val detailPath = targetSubject.detailPath?.takeIf(String::isNotBlank) ?: targetSubject.subjectId ?: id
        val seasons = seasonResources.mapNotNull { resource ->
            val seasonNumber = resource.se ?: return@mapNotNull null
            val episodes = (1..(resource.maxEp ?: 0)).map { episodeNumber ->
                Episode(
                    id = "${detailPath}_${seasonNumber}_$episodeNumber",
                    number = episodeNumber,
                    title = "Episode $episodeNumber"
                )
            }
            Season(
                id = "${detailPath}_$seasonNumber",
                number = seasonNumber,
                title = "Season $seasonNumber",
                episodes = episodes
            )
        }
        val showWithSeasons = subjectToTvShow(targetSubject, seasons)
            ?: throw IllegalStateException("STREAMS series has no usable identifier")
        seasons.forEach { season ->
            season.tvShow = showWithSeasons
            season.episodes.forEach {
                it.tvShow = showWithSeasons
                it.season = season
            }
        }
        if (showWithSeasons.seasons.isEmpty()) {
            val releaseYear = targetSubject.releaseDate?.take(4)?.toIntOrNull()
            val tmdbShow = withTimeoutOrNull(6_000L) {
                TmdbUtils.getTvShow(targetSubject.title.orEmpty(), releaseYear, "en")
            }
            if (tmdbShow != null) return tmdbShow.apply { providerName = name }
        }
        return TmdbUtils.enrichTvShow(showWithSeasons)
    }

    override suspend fun getEpisodesBySeason(seasonId: String): List<Episode> {
        val parts = seasonId.split("_")
        if (parts.size < 2) {
            return if (seasonId.contains('-')) {
                tmdbCatalogProvider.getEpisodesBySeason(seasonId)
            } else {
                emptyList()
            }
        }
        val seasonNumber = parts[1].toIntOrNull() ?: return emptyList()
        return getTvShow(parts.first()).seasons.firstOrNull { it.number == seasonNumber }?.episodes.orEmpty()
    }

    override suspend fun getGenre(id: String, page: Int): Genre {
        val normalizedId = id.lowercase(Locale.US).trim()
        if (normalizedId in setOf("short_tv", "short_series", "shorts")) {
            val shortSeries = ParentalControlUtils.filterItems(getShortTvSeries(page))
            return Genre(id = id, name = "Short TV", shows = shortSeries)
        }
        if (normalizedId in setOf("cdn_all_channels", "cdn_sports", "upcoming_matches", "tmdb_kids_family", "tmdb_anime_universe")) {
            val genre = NexaHomeProvider.getGenre(id, page)
            val filtered = ParentalControlUtils.filterItems(genre.shows)
            return genre.copy(shows = filtered)
        }

        val catalogTargetKey = when {
            normalizedId in setOf("movies", "streams_catalog_movies") -> "movies"
            normalizedId in setOf("tv_shows", "tv shows", "series", "streams_catalog_series") -> "series"
            normalizedId in setOf("kids", "streams_kids") -> "kids"
            normalizedId in setOf("anime", "streams_anime") -> "anime"
            else -> null
        }

        if (catalogTargetKey != null) {
            val catalogRes = runCatching { api.getCatalog(catalogTargetKey, page) }.getOrNull()
            val sections = catalogRes?.sections.orEmpty()
            val banners = catalogRes?.banners.orEmpty()

            val categories = mutableListOf<Category>()
            if (banners.isNotEmpty()) {
                val bannerItems = banners.mapNotNull { subject ->
                    cacheSubject(subject)
                    subjectToAppItem(subject)
                }
                if (bannerItems.isNotEmpty()) {
                    categories.add(Category(Category.FEATURED, bannerItems))
                }
            }

            // Catalog endpoints may return a flat { items: [...] } payload.
            // Include it as a category when no section/banner structure exists.
            val directItems = catalogRes?.items.orEmpty()
            if (sections.isEmpty() && banners.isEmpty() && directItems.isNotEmpty()) {
                val items = directItems.mapNotNull { subject ->
                    cacheSubject(subject)
                    subjectToAppItem(subject)
                }
                if (items.isNotEmpty()) {
                    categories.add(Category(catalogTargetKey.replaceFirstChar { it.uppercase() }, items))
                }
            }

            sections.forEach { section ->
                val sectionTitle = section.title.orEmpty()
                val subjects = section.subjects.orEmpty()
                val items = subjects.mapNotNull { subject ->
                    cacheSubject(subject)
                    subjectToAppItem(subject)
                }
                if (items.isNotEmpty()) {
                    categories.add(Category(sectionTitle.ifBlank { "Category" }, items))
                }
            }

            if (categories.isNotEmpty()) {
                val genreName = when (catalogTargetKey) {
                    "movies" -> "Movies"
                    "series" -> "Series"
                    "kids" -> "Kids"
                    "anime" -> "Anime"
                    else -> catalogTargetKey.replaceFirstChar { it.uppercase() }
                }
                return Genre(id = id, name = genreName, shows = categories)
            }
        }

        return try {
            val isExplicitCategory = normalizedId.startsWith("streams_category:")
            val categoryTitle = if (isExplicitCategory) id.substringAfter("streams_category:").trim() else ""

            val categoryKey = when {
                isExplicitCategory -> categoryTitle.lowercase(Locale.US)
                normalizedId in setOf("kids", "family", "cartoon", "streams_kids") -> "kids"
                normalizedId in setOf("anime", "streams_anime") -> "anime"
                normalizedId in setOf("movies", "streams_catalog_movies") -> "streams_catalog_movies"
                normalizedId in setOf("tv_shows", "tv shows", "series", "streams_catalog_series") -> "streams_catalog_series"
                else -> id.lowercase(Locale.US)
            }
            val searchQuery = normalizedId
                .takeIf { it.startsWith("streams_search:") }
                ?.substringAfter("streams_search:")
                ?.trim()

            val selectedSearchCategory = searchCategories[categoryKey]

            val rawSubjects: List<StreamsSubject>
            var homeMatchedItems: List<AppAdapter.Item> = emptyList()

            if (searchQuery != null) {
                rawSubjects = api.search(searchQuery, page).items.orEmpty()
            } else if (selectedSearchCategory != null) {
                rawSubjects = searchCategorySubjects(selectedSearchCategory, page)
            } else if (isExplicitCategory) {
                val catalogSlug = categoryTitle.lowercase(Locale.US).replace(" ", "_")
                val catalogRes = runCatching { api.getCatalog(catalogSlug, page).items.orEmpty() }.getOrElse { emptyList() }
                if (catalogRes.isNotEmpty()) {
                    rawSubjects = catalogRes
                } else {
                    rawSubjects = emptyList()
                    if (page == 1) {
                        val homeCategories = runCatching { getHome() }.getOrElse { emptyList() }
                        val matchedCategory = homeCategories.firstOrNull {
                            it.name.equals(categoryTitle, ignoreCase = true) || it.name.contains(categoryTitle, ignoreCase = true)
                        }
                        if (matchedCategory != null && matchedCategory.list.isNotEmpty()) {
                            homeMatchedItems = matchedCategory.list
                        }
                    }
                }
            } else {
                rawSubjects = when (categoryKey) {
                    "streams_trending_today" -> getTrendingSubjects(page)
                    "streams_kenyan_content" -> getKenyanSubjects(page)
                    "streams_catalog_movies" -> loadCatalogSubjects("movies", page)
                    "streams_catalog_series" -> loadCatalogSubjects("series", page)
                    "kids" -> loadCatalogSubjects("kids", page, preferredSection = "All")
                    "anime" -> loadCatalogSubjects("anime", page, preferredSection = "All Anime")
                    else -> {
                        val catalogItems = try {
                            api.getCatalog(categoryKey, page).items
                        } catch (_: Exception) {
                            emptyList()
                        }

                        if (catalogItems.isNotEmpty()) catalogItems else try {
                            api.search(if (categoryKey == "kids") "kids cartoons" else categoryKey, page).items.orEmpty()
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                }
            }

            val items = if (homeMatchedItems.isNotEmpty()) {
                homeMatchedItems
            } else {
                rawSubjects.mapNotNull { subject ->
                    cacheSubject(subject)
                    subjectToAppItem(subject)
                }
            }

            val shows = if (items.isNotEmpty()) {
                items
            } else {
                val allCachedItems = subjectCache.values.mapNotNull(::subjectToAppItem)
                when (categoryKey) {
                    "kids" -> allCachedItems.filter { item ->
                        val title = when (item) { is Movie -> item.title; is TvShow -> item.title; else -> "" }.lowercase()
                        title.contains("kids") || title.contains("animation") || title.contains("family") || title.contains("cartoon") || title.contains("disney") || title.contains("lego")
                    }
                    "anime" -> allCachedItems.filter { item ->
                        val title = when (item) { is Movie -> item.title; is TvShow -> item.title; else -> "" }.lowercase()
                        title.contains("anime") || title.contains("naruto") || title.contains("dragon ball") || title.contains("one piece") || title.contains("pokemon") || title.contains("attack on titan")
                    }
                    else -> emptyList()
                }
            }

            val finalShows = if (shows.isNotEmpty()) shows else if (
                categoryKey in setOf("kids", "anime", "streams_catalog_movies", "streams_catalog_series")
            ) {
                emptyList()
            } else {
                val fallbackTitle = if (isExplicitCategory) categoryTitle else categoryKey
                runCatching { MovieBoxProvider.getGenre(fallbackTitle, page).shows }.getOrElse { emptyList() }
            }

            val filteredShows = ParentalControlUtils.filterItems(finalShows)

            Genre(
                id = id,
                name = when {
                    isExplicitCategory -> categoryTitle
                    selectedSearchCategory != null -> selectedSearchCategory.name
                    categoryKey == "kids" -> "Kids"
                    categoryKey == "anime" -> "Anime"
                    categoryKey == "streams_trending_today" -> "Trending Today"
                    categoryKey == "streams_kenyan_content" -> "Kenyan Series & Movies"
                    categoryKey == "streams_catalog_movies" -> "Movies"
                    categoryKey == "streams_catalog_series" -> "Series"
                    else -> searchQuery?.replaceFirstChar { it.uppercase() }
                        ?: id.replaceFirstChar { it.uppercase() }
                },
                shows = filteredShows
            )
        } catch (e: Exception) {
            Log.e("StreamsProvider", "Error in getGenre for $id", e)
            val fallbackTitle = if (id.startsWith("streams_category:")) id.substringAfter("streams_category:") else id
            Genre(
                id = id,
                name = when (normalizedId) {
                    "streams_trending_today" -> "Trending Today"
                    "streams_kenyan_content" -> "Kenyan Series & Movies"
                    else -> fallbackTitle.removePrefix("streams_search:").replaceFirstChar { it.uppercase() }
                },
                shows = emptyList()
            )
        }
    }

    override suspend fun getPeople(id: String, page: Int): People = People(id = id, name = id)

    private suspend fun resolveTmdbVideoType(videoType: Video.Type): Video.Type? {
        return try {
            when (videoType) {
                is Video.Type.Episode -> {
                    val rawId = videoType.tvShow.id
                    if (rawId.toIntOrNull() != null) {
                        videoType
                    } else {
                        val rawTitle = videoType.tvShow.title
                        val cleanTitle = rawTitle.replace(Regex("""\s*\[.*?\]"""), "").trim()
                        val tmdbShow = TmdbUtils.getTvShow(cleanTitle.ifBlank { rawTitle })
                        if (tmdbShow != null) {
                            videoType.copy(
                                tvShow = videoType.tvShow.copy(
                                    id = tmdbShow.id,
                                    imdbId = tmdbShow.imdbId ?: videoType.tvShow.imdbId
                                )
                            )
                        } else null
                    }
                }
                is Video.Type.Movie -> {
                    val rawId = videoType.id
                    if (rawId.toIntOrNull() != null) {
                        videoType
                    } else {
                        val rawTitle = videoType.title
                        val cleanTitle = rawTitle.replace(Regex("""\s*\[.*?\]"""), "").trim()
                        val tmdbMovie = TmdbUtils.getMovie(cleanTitle.ifBlank { rawTitle })
                        if (tmdbMovie != null) {
                            videoType.copy(
                                id = tmdbMovie.id,
                                imdbId = tmdbMovie.imdbId ?: videoType.imdbId
                            )
                        } else null
                    }
                }
            }
        } catch (e: Exception) {
            Log.w("StreamsProvider", "Failed to resolve TMDB videoType", e)
            null
        }
    }

    override suspend fun getServers(id: String, videoType: Video.Type): List<Video.Server> {
        val servers = mutableListOf<Video.Server>()

        val rawPath = when (videoType) {
            is Video.Type.Episode -> videoType.tvShow.id.takeIf(String::isNotBlank)
                ?: id.substringBefore("_")
            else -> id.substringBefore("_")
        }
        val path = if (rawPath.toIntOrNull() != null) {
            val title = when (videoType) {
                is Video.Type.Episode -> videoType.tvShow.title
                is Video.Type.Movie -> videoType.title
            }
            val releaseYear = when (videoType) {
                is Video.Type.Episode -> videoType.tvShow.releaseDate?.take(4)?.toIntOrNull()
                is Video.Type.Movie -> videoType.releaseDate.take(4).toIntOrNull()
            }
            if (title.isNotBlank()) {
                val expectedType = if (videoType is Video.Type.Episode) 2 else 1
                runCatching {
                    findSubject(title, expectedType, releaseYear).detailPath
                }.getOrNull() ?: rawPath
            } else rawPath
        } else rawPath

        // 1. Primary main servers: STREAMS backend playback servers (same as download)
        try {
            val streamServers = getMovieBoxDownloadServersOnly(path, videoType)
            if (streamServers.isNotEmpty()) {
                servers.addAll(streamServers)
            }
        } catch (e: Exception) {
            Log.w("StreamsProvider", "Primary STREAMS playback servers failed for $path", e)
        }

        // 2. MovieBox fallback
        if (servers.isEmpty()) {
            try {
                withTimeoutOrNull(3_500) {
                    servers.addAll(MovieBoxProvider.getServers(path, videoType))
                }
            } catch (e: Exception) {
                Log.w("StreamsProvider", "MovieBox fallback failed for $path", e)
            }
        }

        val tmdbVideoType = resolveTmdbVideoType(videoType)

        // 3. VixSrc fallback
        if (servers.isEmpty() && tmdbVideoType != null) {
            try {
                servers.add(VixSrcExtractor().server(tmdbVideoType))
            } catch (e: Exception) {
                Log.w("StreamsProvider", "Failed to add VixSrc server", e)
            }
        }

        // 4. Fallback multi-embed servers
        if (tmdbVideoType != null) {
            try {
                servers.addAll(
                    listOf(
                        TwoEmbedExtractor().server(tmdbVideoType),
                        VidsrcNetExtractor().server(tmdbVideoType),
                        VidLinkExtractor().server(tmdbVideoType),
                        VidsrcRuExtractor().server(tmdbVideoType),
                        VidflixExtractor().server(tmdbVideoType),
                        VidsrcToExtractor().server(tmdbVideoType),
                        PrimeSrcExtractor().server(tmdbVideoType)
                    )
                )
            } catch (e: Exception) {
                Log.w("StreamsProvider", "Failed to add multi-embed fallbacks", e)
            }
        }

        return servers
    }

    override suspend fun getVideo(server: Video.Server): Video {
        if (server.video != null) return server.video!!
        val url = server.src.ifEmpty { server.id }
        return Extractor.extract(url, server)
    }

    suspend fun getDownloadServers(
        title: String,
        releaseDate: String?,
        videoType: Video.Type,
        contentId: String? = null
    ): List<Video.Server> {
        val expectedType = if (videoType is Video.Type.Episode) 2 else 1
        val directPath = contentId?.takeIf {
            it.isNotBlank() && it.toLongOrNull() == null && !it.contains("_")
        }
        if (directPath != null) {
            val directSubject = subjectCache[directPath] ?: try {
                api.getDetail(directPath).subject
            } catch (e: Exception) {
                Log.w("StreamsProvider", "Could not verify HOME identifier $directPath", e)
                null
            }
            if (directSubject != null &&
                directSubject.typeCode == expectedType &&
                (title.isBlank() || titlesMatch(title, releaseDate, directSubject))
            ) {
                cacheSubject(directSubject)
                val directVideoType = when (videoType) {
                    is Video.Type.Episode -> videoType.copy(tvShow = videoType.tvShow.copy(id = directPath))
                    else -> videoType
                }
                val directServers = getMovieBoxDownloadServersOnly(directPath, directVideoType)
                if (directServers.isNotEmpty()) return directServers
            }
        }
        val releaseYear = releaseDate?.take(4)?.toIntOrNull()

        val cached = subjectCache.values.filter { subject ->
            subject.typeCode == expectedType && (title.isBlank() || titlesMatch(title, releaseDate, subject))
        }
        val cachedMatch = chooseTitleMatch(cached, releaseYear, title)
        val subject = cachedMatch ?: findSubject(title, expectedType, releaseYear)
        val detailPath = subject.detailPath?.takeIf(String::isNotBlank)
            ?: throw IllegalStateException("STREAMS has no playable path for \"$title\"")
        cacheSubject(subject)

        val streamsType = when (videoType) {
            is Video.Type.Episode -> videoType.copy(tvShow = videoType.tvShow.copy(id = detailPath))
            else -> videoType
        }
        val servers = getMovieBoxDownloadServersOnly(detailPath, streamsType)
        if (servers.isEmpty()) throw IllegalStateException("STREAMS returned no playable sources for \"$title\"")
        return servers
    }

    /**
     * Retrieves download servers strictly from the Vercel MovieBox API endpoint (movie-box),
     * excluding VixSrc and fallback extractors.
     */
    private suspend fun getMovieBoxDownloadServersOnly(
        path: String,
        videoType: Video.Type
    ): List<Video.Server> {
        val servers = mutableListOf<Video.Server>()

        val (season, episode) = when (videoType) {
            is Video.Type.Episode -> videoType.season.number to videoType.number
            else -> 0 to 0
        }

        val playbackServers = try {
            val rawPlayback = api.getPlayback(path, season, episode)
            val playback = if (rawPlayback.streams.isNullOrEmpty() && season == 0 && episode == 0) {
                runCatching { api.getPlayback(path, 1, 1) }.getOrDefault(rawPlayback)
            } else {
                rawPlayback
            }
            playback.streams.orEmpty().mapNotNull { stream ->
                val url = stream.url?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                if (stream.vipLocked == true) return@mapNotNull null
                val subtitles = try {
                    api.getCaptions(path, stream.id, season, episode).mapNotNull { caption ->
                        val captionUrl = caption.url?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                        Video.Subtitle(
                            label = caption.lanName ?: caption.lan ?: "Subtitle",
                            file = captionUrl,
                            language = caption.lan,
                            default = caption.lan?.startsWith("en", ignoreCase = true) == true
                        )
                    }
                } catch (e: Exception) {
                    Log.w("StreamsProvider", "Could not load captions for $path", e)
                    emptyList()
                }
                val resolution = stream.resolutions?.toIntOrNull()
                    ?: Regex("""\d{3,4}""").find(stream.resolutions.orEmpty())?.value?.toIntOrNull()
                val format = stream.format.orEmpty()
                val mimeType = if (format.contains("m3u8", true) || format.contains("hls", true)) {
                    "application/x-mpegURL"
                } else {
                    "video/mp4"
                }
                Video.Server(
                    id = "streams_${stream.id ?: url}_$resolution",
                    name = buildString {
                        if (resolution != null) append("${resolution}p")
                        else append("STREAMS")
                        if (format.isNotBlank()) append(" ($format)")
                    },
                    src = url
                ).apply {
                    video = Video(
                        source = url,
                        subtitles = subtitles,
                        headers = mapOf(
                            "Referer" to "https://themoviebox.xyz/",
                            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
                        ),
                        type = mimeType
                    )
                }
            }
        } catch (e: Exception) {
            Log.w("StreamsProvider", "Playback API failed for download on $path", e)
            emptyList()
        }

        val sortedPlaybackServers = playbackServers.sortedByDescending { server ->
            Regex("""(\d{3,4})p""").find(server.name)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        }
        if (sortedPlaybackServers.isNotEmpty()) {
            servers.addAll(sortedPlaybackServers)
        } else {
            try {
                servers.addAll(MovieBoxProvider.getServers(path, videoType))
            } catch (e: Exception) {
                Log.w("StreamsProvider", "MovieBox fallback failed for download on $path", e)
            }
        }

        return servers
    }

    private suspend fun findSubject(title: String, type: Int, releaseYear: Int?): StreamsSubject {
        val candidates = mutableListOf<StreamsSubject>()

        try {
            candidates += api.search(title, 1).items.orEmpty()
        } catch (e: Exception) {
            Log.w("StreamsProvider", "Search failed while resolving HOME download for $title", e)
        }

        if (                candidates.none {
            it.typeCode == type && titlesMatch(title, releaseYear?.toString(), it)
        }) {
            try {
                val home = api.getHome()
                home.operatingList.orEmpty().forEach { section ->
                    if (section.type == "BANNER") {
                        candidates += section.banner?.items.orEmpty().mapNotNull { it.subject }
                    } else {
                        candidates += section.subjects.orEmpty()
                    }
                }
            } catch (e: Exception) {
                Log.w("StreamsProvider", "Home lookup failed while resolving HOME download for $title", e)
            }
        }

        val titleMatches = candidates.filter {
            it.typeCode == type && titlesMatch(title, releaseYear?.toString(), it)
        }
        if (titleMatches.isEmpty()) {
            val category = if (type == 2) "tv" else "movies"
            for (page in 1..5) {
                val result = try {
                    api.getCatalog(category, page)
                } catch (e: Exception) {
                    Log.w("StreamsProvider", "Catalog lookup failed for $title (page $page)", e)
                    break
                }
                candidates += result.items.orEmpty()
                if (result.items.isNullOrEmpty() || result.nextPage == null) break
                val matches = candidates.filter {
                    it.typeCode == type && titlesMatch(title, releaseYear?.toString(), it)
                }
                if (matches.isNotEmpty()) break
            }
        }

        if (candidates.none {
                it.typeCode == type && titlesMatch(title, releaseYear?.toString(), it)
            }
        ) {
            try {
                val movieBoxResults = MovieBoxProvider.search(title, 1, null)
                candidates += movieBoxResults.mapNotNull { item ->
                    val show = item as? Show ?: return@mapNotNull null
                    val itemType = when (show) {
                        is Movie -> 1
                        is TvShow -> 2
                    }
                    if (itemType != type) return@mapNotNull null
                    StreamsSubject(
                        subjectId = show.id,
                        subjectType = itemType,
                        title = show.title,
                        releaseDate = show.released?.let { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(it.time) },
                        detailPath = show.id
                    )
                }
            } catch (e: Exception) {
                Log.w("StreamsProvider", "MovieBox lookup failed while resolving HOME download for $title", e)
            }
        }

        return chooseTitleMatch(
            candidates.filter {
                it.typeCode == type && titlesMatch(title, releaseYear?.toString(), it)
            },
            releaseYear,
            title
        ) ?: throw IllegalStateException("Could not match \"$title\" to a STREAMS title")
    }

    private fun chooseTitleMatch(
        matches: List<StreamsSubject>,
        releaseYear: Int?,
        title: String
    ): StreamsSubject? {
        if (matches.isEmpty()) return null
        if (releaseYear != null) {
            val yearMatches = matches.filter { it.releaseDate?.take(4)?.toIntOrNull() == releaseYear }
            if (yearMatches.size == 1) return yearMatches.first()
            if (yearMatches.size > 1) {
                throw IllegalStateException("Multiple STREAMS titles match \"$title\" ($releaseYear)")
            }
        }
        return matches.distinctBy { it.detailPath ?: it.subjectId }.singleOrNull()
            ?: throw IllegalStateException("Multiple STREAMS titles match \"$title\"")
    }

    private suspend fun loadDetail(id: String): Pair<StreamsSubject?, List<StreamsSeasonRes>> {
        val path = id.trim()
        val cached = subjectCache[path]
        return try {
            val detail = api.getDetail(path)
            val subject = detail.subject ?: cached
            if (subject != null) cacheSubject(subject)
            subject to detail.seasonResources
        } catch (e: Exception) {
            Log.w("StreamsProvider", "Failed to fetch detail for $path", e)
            cached to emptyList()
        }
    }

    private fun cacheSubject(subject: StreamsSubject) {
        val path = subject.detailPath?.takeIf(String::isNotBlank) ?: subject.subjectId
        if (!path.isNullOrBlank()) subjectCache[path] = subject
    }

    private suspend fun loadCatalogSubjects(
        catalog: String,
        page: Int,
        preferredSection: String? = null
    ): List<StreamsSubject> {
        val fallback = cachedCatalogSubjects(catalog, page)
        return try {
            val response = withTimeoutOrNull(CATALOG_READ_TIMEOUT_MS) {
                api.getCatalog(catalog, page)
            }
            val fetched = response?.let { catalogResponse ->
                preferredSection?.let(catalogResponse::itemsFromSection)?.ifEmpty { catalogResponse.items }
                    ?: catalogResponse.items
            }.orEmpty()
            if (fetched.isNotEmpty()) {
                cacheCatalogSubjects(catalog, page, fetched)
                fetched
            } else {
                if (response == null) {
                    Log.w("StreamsProvider", "$catalog catalog timed out; using ${fallback.size} cached titles")
                }
                fallback
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w("StreamsProvider", "$catalog catalog failed; using ${fallback.size} cached titles", e)
            fallback
        }
    }

    private fun catalogCacheKey(catalog: String, page: Int): String = "${catalog.lowercase(Locale.US)}:$page"

    private fun seedCatalogSubjects(catalog: String, subjects: List<StreamsSubject>) {
        if (subjects.isEmpty()) return
        catalogSubjectCache.putIfAbsent(catalogCacheKey(catalog, 1), subjects.toList())
    }

    private fun cacheCatalogSubjects(catalog: String, page: Int, subjects: List<StreamsSubject>) {
        if (subjects.isEmpty()) return
        catalogSubjectCache[catalogCacheKey(catalog, page)] = subjects.toList()
        subjects.forEach(::cacheSubject)
    }

    private fun cachedCatalogSubjects(catalog: String, page: Int): List<StreamsSubject> {
        catalogSubjectCache[catalogCacheKey(catalog, page)]
            ?.takeIf { it.isNotEmpty() }
            ?.let { return it }
        if (page != 1) return emptyList()

        val requiredType = when (catalog.lowercase(Locale.US)) {
            "movies" -> 1
            "series" -> 2
            else -> return emptyList()
        }
        return subjectCache.values
            .filter { it.typeCode == requiredType && (requiredType != 2 || !it.isShortSeries()) }
            .distinctBy { it.detailPath ?: it.subjectId ?: it.title }
            .sortedByDescending { it.releaseDate.orEmpty() }
    }

    private fun subjectToAppItem(subject: StreamsSubject): AppAdapter.Item? {
        if (ParentalControlUtils.isParentalControlOrFamilyActive()) {
            val textToTest = buildString {
                append(subject.title.orEmpty()).append(" ")
                append(subject.description.orEmpty()).append(" ")
                append(subject.genreText.orEmpty()).append(" ")
                append(subject.country.orEmpty()).append(" ")
                append(subject.posterImageUrl.orEmpty()).append(" ")
                append(subject.backdropImageUrl.orEmpty()).append(" ")
                append(subject.detailPath.orEmpty()).append(" ")
                append(subject.subjectId.orEmpty())
            }
            if (ParentalControlUtils.isMatureText(textToTest)) {
                return null
            }
        }
        val item = if (subject.isTv) subjectToTvShow(subject) else subjectToMovie(subject)
        return item?.takeIf { !ParentalControlUtils.isParentalControlOrFamilyActive() || !ParentalControlUtils.isMatureContent(it) }
    }

    private fun subjectToMovie(subject: StreamsSubject): Movie? {
        val id = subject.detailPath?.takeIf(String::isNotBlank) ?: subject.subjectId ?: return null
        val genres = subject.genreText.orEmpty().split(",").map(String::trim).filter(String::isNotEmpty)
            .map { Genre(id = it, name = it) }
        return Movie(
            id = id,
            title = subject.title ?: id,
            overview = subject.description,
            released = subject.releaseDate,
            rating = subject.imdbRatingValue?.toDoubleOrNull(),
            poster = subject.posterImageUrl,
            banner = subject.backdropImageUrl,
            providerName = name,
            genres = genres
        )
    }

    private fun subjectToTvShow(subject: StreamsSubject, seasons: List<Season> = emptyList()): TvShow? {
        val id = subject.detailPath?.takeIf(String::isNotBlank) ?: subject.subjectId ?: return null
        val genres = subject.genreText.orEmpty().split(",").map(String::trim).filter(String::isNotEmpty)
            .map { Genre(id = it, name = it) }
        return TvShow(
            id = id,
            title = subject.title ?: id,
            overview = subject.description,
            released = subject.releaseDate,
            rating = subject.imdbRatingValue?.toDoubleOrNull(),
            poster = subject.posterImageUrl,
            banner = subject.backdropImageUrl,
            providerName = name,
            seasons = seasons,
            genres = genres
        )
    }

    private fun normalizeTitle(title: String): String =
        Normalizer.normalize(title, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]"), "")

    private fun titlesMatch(
        homeTitle: String,
        homeReleaseDate: String?,
        subject: StreamsSubject
    ): Boolean {
        if (normalizeTitle(homeTitle) != normalizeTitle(subject.title.orEmpty())) return false
        val homeYear = homeReleaseDate?.take(4)?.toIntOrNull() ?: return true
        val streamsYear = subject.releaseDate?.take(4)?.toIntOrNull() ?: return true
        return homeYear == streamsYear
    }
}
