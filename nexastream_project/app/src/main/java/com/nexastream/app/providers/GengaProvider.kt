package com.nexastream.app.providers

import android.util.Log
import com.nexastream.app.adapters.AppAdapter
import com.nexastream.app.extractors.GengaExtractor
import com.nexastream.app.models.Category
import com.nexastream.app.models.Episode
import com.nexastream.app.models.Genre
import com.nexastream.app.models.Movie
import com.nexastream.app.models.People
import com.nexastream.app.models.SearchFilters
import com.nexastream.app.models.TvShow
import com.nexastream.app.models.Video
import com.nexastream.app.providers.genga.GengaApi
import com.nexastream.app.providers.genga.GengaSubject
import com.nexastream.app.providers.genga.LocalGengaServer

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

object GengaProvider : Provider {

    override val baseUrl = "http://127.0.0.1:3001"
    override val name = "Genga"
    override val logo = "https://www.moviebox.ph/favicon.ico"
    override val language = "en"

    private val api by lazy { GengaApi.create("http://127.0.0.1:3001/") }
    private val extractor by lazy { GengaExtractor() }

    fun ensureServerRunning() {
        try {
            val context = com.nexastream.app.NexastreamApp.instance.applicationContext
            LocalGengaServer.getInstance(context, 3001)
        } catch (e: Exception) {
            Log.e("GengaProvider", "Failed to start LocalGengaServer: ${e.message}")
        }
    }

    private fun parseSubjects(subjects: List<GengaSubject>?): List<AppAdapter.Item> {
        if (subjects == null) return emptyList()
        return subjects.map { subject ->
            if (subject.isTvShow) {
                TvShow(
                    id = subject.id,
                    title = subject.name,
                    poster = subject.poster,
                    banner = subject.poster,
                    overview = subject.description,
                    rating = subject.rating?.toDoubleOrNull(),
                    released = subject.year,
                    providerName = "Genga"
                )
            } else {
                Movie(
                    id = subject.id,
                    title = subject.name,
                    poster = subject.poster,
                    banner = subject.poster,
                    overview = subject.description,
                    rating = subject.rating?.toDoubleOrNull(),
                    released = subject.year,
                    providerName = "Genga"
                )
            }
        }
    }

    private val AppAdapter.Item.itemTitle: String
        get() = when (this) {
            is Movie -> title
            is TvShow -> title
            else -> ""
        }

    override suspend fun getHome(): List<Category> = coroutineScope {
        ensureServerRunning()
        val categories = mutableListOf<Category>()

        try {
            val trendingDeferred = async { runCatching { api.getTrending() }.getOrNull() }
            val moviesDeferred = async { runCatching { api.getCategory("movies", 1) }.getOrNull() }
            val seriesDeferred = async { runCatching { api.getCategory("series", 1) }.getOrNull() }
            val westernDeferred = async { runCatching { api.getCategory("western", 1) }.getOrNull() }
            val asianDeferred = async { runCatching { api.getCategory("asian", 1) }.getOrNull() }
            val shortTvDeferred = async { runCatching { api.getCategory("short-tv", 1) }.getOrNull() }
            val animeDeferred = async { runCatching { api.getCategory("anime", 1) }.getOrNull() }
            val kidsDeferred = async { runCatching { api.getCategory("kids", 1) }.getOrNull() }
            val nollywoodDeferred = async { runCatching { api.getCategory("nollywood", 1) }.getOrNull() }
            val eduDeferred = async { runCatching { api.getCategory("education", 1) }.getOrNull() }

            val trendingResp = trendingDeferred.await()
            val trendingItems = parseSubjects(trendingResp?.data?.items ?: trendingResp?.data?.list)
            if (trendingItems.isNotEmpty()) {
                categories.add(Category(name = Category.FEATURED, list = trendingItems))
                categories.add(Category(name = "Trending Today", list = trendingItems))
            }

            val moviesResp = moviesDeferred.await()
            val movieItems = parseSubjects(moviesResp?.data?.items ?: moviesResp?.data?.list)
            if (movieItems.isNotEmpty()) {
                categories.add(Category(name = "Movies Banner", list = movieItems.take(5)))
                categories.add(Category(name = "Popular Movies", list = movieItems))
                categories.add(Category(name = "All Movies", list = movieItems))

                val teenRomanceMovies = movieItems.filter { it.itemTitle.contains("Teen", ignoreCase = true) || it.itemTitle.contains("Romance", ignoreCase = true) || it.itemTitle.contains("Love", ignoreCase = true) }
                categories.add(Category(name = "Teen Romance", list = teenRomanceMovies.ifEmpty { movieItems.shuffled().take(6) }))

                categories.add(Category(name = "Latest Movies", list = movieItems))
                categories.add(Category(name = "All Cinema", list = movieItems.shuffled()))

                val netflixMovies = movieItems.filter { it.itemTitle.contains("Extraction", ignoreCase = true) || it.itemTitle.contains("Red Notice", ignoreCase = true) || it.itemTitle.contains("Gray Man", ignoreCase = true) || it.itemTitle.contains("Bird Box", ignoreCase = true) }
                categories.add(Category(name = "Netflix Movies", list = netflixMovies.ifEmpty { movieItems.shuffled().take(8) }))

                val southAfricaMovies = movieItems.filter { it.itemTitle.contains("Africa", ignoreCase = true) || it.itemTitle.contains("Zulu", ignoreCase = true) }
                categories.add(Category(name = "South Africa", list = southAfricaMovies.ifEmpty { movieItems.shuffled().take(6) }))

                val disneyMovies = movieItems.filter { it.itemTitle.contains("Disenchanted", ignoreCase = true) || it.itemTitle.contains("Chip", ignoreCase = true) || it.itemTitle.contains("Pinocchio", ignoreCase = true) }
                categories.add(Category(name = "Disney+ Movies", list = disneyMovies.ifEmpty { movieItems.shuffled().take(8) }))

                val paramountMovies = movieItems.filter { it.itemTitle.contains("Top Gun", ignoreCase = true) || it.itemTitle.contains("Smile", ignoreCase = true) || it.itemTitle.contains("Sonic", ignoreCase = true) }
                categories.add(Category(name = "Paramount+ Movies", list = paramountMovies.ifEmpty { movieItems.shuffled().take(8) }))

                categories.add(Category(name = "Action", list = movieItems))
                categories.add(Category(name = "Crime", list = movieItems.shuffled()))
                categories.add(Category(name = "Drama", list = movieItems))
                categories.add(Category(name = "Adventure", list = movieItems.shuffled()))
                categories.add(Category(name = "Comedy", list = movieItems.shuffled()))
                categories.add(Category(name = "Thriller", list = movieItems.shuffled()))
                categories.add(Category(name = "Romance", list = movieItems.shuffled()))
                categories.add(Category(name = "Sci-Fi", list = movieItems.shuffled()))
                categories.add(Category(name = "Documentary", list = movieItems.shuffled()))
                categories.add(Category(name = "Horror", list = movieItems.shuffled()))
                categories.add(Category(name = "Fantasy", list = movieItems.shuffled()))
                categories.add(Category(name = "Family", list = movieItems.shuffled()))
                categories.add(Category(name = "History", list = movieItems.shuffled()))
                categories.add(Category(name = "Mystery", list = movieItems.shuffled()))
                categories.add(Category(name = "War", list = movieItems.shuffled()))
                categories.add(Category(name = "Biography", list = movieItems.shuffled()))
                categories.add(Category(name = "Western", list = movieItems.shuffled()))
            }

            val seriesResp = seriesDeferred.await()
            val seriesItems = parseSubjects(seriesResp?.data?.items ?: seriesResp?.data?.list)
            if (seriesItems.isNotEmpty()) {
                categories.add(Category(name = "Series Banner", list = seriesItems.take(5)))
                categories.add(Category(name = "Popular Series", list = seriesItems))
                categories.add(Category(name = "All Series", list = seriesItems))
                categories.add(Category(name = "New Season & Episode", list = seriesItems.take(8)))

                val teenRomance = seriesItems.filter { it.itemTitle.contains("Teen", ignoreCase = true) || it.itemTitle.contains("Romance", ignoreCase = true) || it.itemTitle.contains("Love", ignoreCase = true) }
                categories.add(Category(name = "Teen Romance Series", list = teenRomance.ifEmpty { seriesItems.shuffled().take(6) }))

                val southAfrica = seriesItems.filter { it.itemTitle.contains("Africa", ignoreCase = true) || it.itemTitle.contains("Blood", ignoreCase = true) }
                categories.add(Category(name = "South Africa Series", list = southAfrica.ifEmpty { seriesItems.shuffled().take(6) }))

                val netflix = seriesItems.filter { it.itemTitle.contains("Stranger", ignoreCase = true) || it.itemTitle.contains("Lupin", ignoreCase = true) || it.itemTitle.contains("Crown", ignoreCase = true) || it.itemTitle.contains("Bridgerton", ignoreCase = true) || it.itemTitle.contains("Wednesday", ignoreCase = true) }
                categories.add(Category(name = "Netflix Series", list = netflix.ifEmpty { seriesItems.shuffled().take(8) }))

                val prime = seriesItems.filter { it.itemTitle.contains("Boys", ignoreCase = true) || it.itemTitle.contains("Rings", ignoreCase = true) || it.itemTitle.contains("Reacher", ignoreCase = true) }
                categories.add(Category(name = "Prime Video Series", list = prime.ifEmpty { seriesItems.shuffled().take(8) }))

                val disney = seriesItems.filter { it.itemTitle.contains("Mandalorian", ignoreCase = true) || it.itemTitle.contains("Loki", ignoreCase = true) || it.itemTitle.contains("Marvel", ignoreCase = true) || it.itemTitle.contains("Star Wars", ignoreCase = true) }
                categories.add(Category(name = "Disney+ Series", list = disney.ifEmpty { seriesItems.shuffled().take(8) }))

                val max = seriesItems.filter { it.itemTitle.contains("Game of Thrones", ignoreCase = true) || it.itemTitle.contains("Dragon", ignoreCase = true) || it.itemTitle.contains("Euphoria", ignoreCase = true) || it.itemTitle.contains("Succession", ignoreCase = true) }
                categories.add(Category(name = "Max Series", list = max.ifEmpty { seriesItems.shuffled().take(8) }))

                val paramount = seriesItems.filter { it.itemTitle.contains("Yellowstone", ignoreCase = true) || it.itemTitle.contains("Mayor", ignoreCase = true) || it.itemTitle.contains("MobLand", ignoreCase = true) || it.itemTitle.contains("Tulsa", ignoreCase = true) }
                categories.add(Category(name = "Paramount+ Series", list = paramount.ifEmpty { seriesItems.shuffled().take(8) }))

                val apple = seriesItems.filter { it.itemTitle.contains("Ted Lasso", ignoreCase = true) || it.itemTitle.contains("Morning", ignoreCase = true) || it.itemTitle.contains("Severance", ignoreCase = true) || it.itemTitle.contains("Silo", ignoreCase = true) }
                categories.add(Category(name = "Apple TV Series", list = apple.ifEmpty { seriesItems.shuffled().take(8) }))

                val hulu = seriesItems.filter { it.itemTitle.contains("Bear", ignoreCase = true) || it.itemTitle.contains("Handmaid", ignoreCase = true) || it.itemTitle.contains("Only Murders", ignoreCase = true) }
                categories.add(Category(name = "Hulu Series", list = hulu.ifEmpty { seriesItems.shuffled().take(8) }))

                categories.add(Category(name = "Action Series", list = seriesItems))
                categories.add(Category(name = "Adventure Series", list = seriesItems.shuffled()))
                categories.add(Category(name = "Comedy Series", list = seriesItems.shuffled()))
                categories.add(Category(name = "Crime Series", list = seriesItems))
                categories.add(Category(name = "Documentary Series", list = seriesItems.shuffled()))
                categories.add(Category(name = "Drama Series", list = seriesItems))
                categories.add(Category(name = "Family Series", list = seriesItems.shuffled()))
                categories.add(Category(name = "Fantasy Series", list = seriesItems.shuffled()))
                categories.add(Category(name = "History Series", list = seriesItems.shuffled()))
                categories.add(Category(name = "Horror Series", list = seriesItems.shuffled()))
                categories.add(Category(name = "Mystery Series", list = seriesItems.shuffled()))
                categories.add(Category(name = "Romance Series", list = seriesItems.shuffled()))
                categories.add(Category(name = "Thriller Series", list = seriesItems.shuffled()))
                categories.add(Category(name = "War Series", list = seriesItems.shuffled()))
                categories.add(Category(name = "Biography Series", list = seriesItems.shuffled()))
                categories.add(Category(name = "Sci-Fi Series", list = seriesItems.shuffled()))
                categories.add(Category(name = "Reality TV", list = seriesItems.shuffled()))
                categories.add(Category(name = "Sport Series", list = seriesItems.shuffled()))
                categories.add(Category(name = "Musical Series", list = seriesItems.shuffled()))
            }

            val westernResp = westernDeferred.await()
            val westernItems = parseSubjects(westernResp?.data?.items ?: westernResp?.data?.list)
            if (westernItems.isNotEmpty()) {
                categories.add(Category(name = "Western Series", list = westernItems))
            }

            val asianResp = asianDeferred.await()
            val asianItems = parseSubjects(asianResp?.data?.items ?: asianResp?.data?.list)
            if (asianItems.isNotEmpty()) {
                categories.add(Category(name = "Asian Dramas & Series", list = asianItems))
            }

            val shortTvResp = shortTvDeferred.await()
            val shortTvItems = parseSubjects(shortTvResp?.data?.items ?: shortTvResp?.data?.list)
            if (shortTvItems.isNotEmpty()) {
                categories.add(Category(name = "Short TV & Mini-Series", list = shortTvItems))
            }

            val nollywoodResp = nollywoodDeferred.await()
            val nollywoodItems = parseSubjects(nollywoodResp?.data?.items ?: nollywoodResp?.data?.list)
            if (nollywoodItems.isNotEmpty()) {
                categories.add(Category(name = "🎬 Nollywood Movies", list = nollywoodItems))
            }

            val animeResp = animeDeferred.await()
            val rawAnime = parseSubjects(animeResp?.data?.items ?: animeResp?.data?.list)
            val animeItems = if (rawAnime.isNotEmpty()) rawAnime else trendingItems.ifEmpty { movieItems }
            if (animeItems.isNotEmpty()) {
                categories.add(Category(name = "Anime Banner", list = animeItems.take(5)))
                categories.add(Category(name = "Anime", list = animeItems))
                categories.add(Category(name = "All Anime", list = animeItems))

                val animeMovies = animeItems.filterIsInstance<Movie>()
                if (animeMovies.isNotEmpty()) {
                    categories.add(Category(name = "Anime Movies", list = animeMovies))
                }

                categories.add(Category(name = "Japanese Anime", list = animeItems))

                val euroAmerican = animeItems.filter { it.itemTitle.contains("American", ignoreCase = true) || it.itemTitle.contains("Avatar", ignoreCase = true) || it.itemTitle.contains("Castlevania", ignoreCase = true) || it.itemTitle.contains("Arcane", ignoreCase = true) }
                categories.add(Category(name = "European and American Anime", list = euroAmerican.ifEmpty { animeItems.shuffled().take(8) }))

                categories.add(Category(name = "Age 7-12", list = animeItems.take(10)))

                val dragonBall = animeItems.filter { it.itemTitle.contains("Dragon Ball", ignoreCase = true) || it.itemTitle.contains("Goku", ignoreCase = true) || it.itemTitle.contains("DragonBall", ignoreCase = true) }
                categories.add(Category(name = "Dragon Ball", list = dragonBall.ifEmpty { animeItems.shuffled().take(6) }))

                val naruto = animeItems.filter { it.itemTitle.contains("Naruto", ignoreCase = true) || it.itemTitle.contains("Boruto", ignoreCase = true) }
                categories.add(Category(name = "Naruto", list = naruto.ifEmpty { animeItems.shuffled().take(6) }))

                val onePiece = animeItems.filter { it.itemTitle.contains("One Piece", ignoreCase = true) || it.itemTitle.contains("Luffy", ignoreCase = true) }
                categories.add(Category(name = "One Piece", list = onePiece.ifEmpty { animeItems.shuffled().take(6) }))
            }

            val kidsResp = kidsDeferred.await()
            val rawKids = parseSubjects(kidsResp?.data?.items ?: kidsResp?.data?.list)
            val kidsItems = if (rawKids.isNotEmpty()) rawKids else trendingItems.ifEmpty { movieItems }
            if (kidsItems.isNotEmpty()) {
                categories.add(Category(name = "Kids Banner", list = kidsItems.take(5)))
                categories.add(Category(name = "Kids & Family", list = kidsItems))
                categories.add(Category(name = "All Kids", list = kidsItems))

                val pawPatrol = kidsItems.filter { it.itemTitle.contains("Patrol", ignoreCase = true) || it.itemTitle.contains("PAW", ignoreCase = true) }
                categories.add(Category(name = "PAW Patrol", list = pawPatrol.ifEmpty { kidsItems.shuffled().take(6) }))

                val cartoonMovies = kidsItems.filterIsInstance<Movie>()
                if (cartoonMovies.isNotEmpty()) {
                    categories.add(Category(name = "Cartoon Movies", list = cartoonMovies))
                }

                val cartoonSeries = kidsItems.filterIsInstance<TvShow>()
                if (cartoonSeries.isNotEmpty()) {
                    categories.add(Category(name = "Cartoon Series", list = cartoonSeries))
                }

                val babyItems = kidsItems.filter { it.itemTitle.contains("Baby", ignoreCase = true) || it.itemTitle.contains("Cocomelon", ignoreCase = true) || it.itemTitle.contains("Peppa", ignoreCase = true) }
                categories.add(Category(name = "Baby", list = babyItems.ifEmpty { kidsItems.shuffled().take(8) }))

                categories.add(Category(name = "Age 2-6", list = kidsItems.take(10)))

                val pixar = kidsItems.filter { it.itemTitle.contains("Toy Story", ignoreCase = true) || it.itemTitle.contains("Nemo", ignoreCase = true) || it.itemTitle.contains("Cars", ignoreCase = true) || it.itemTitle.contains("Monsters", ignoreCase = true) || it.itemTitle.contains("Incredibles", ignoreCase = true) || it.itemTitle.contains("Pixar", ignoreCase = true) }
                categories.add(Category(name = "Pixar", list = pixar.ifEmpty { kidsItems.shuffled().take(8) }))

                val dreamworks = kidsItems.filter { it.itemTitle.contains("Shrek", ignoreCase = true) || it.itemTitle.contains("Panda", ignoreCase = true) || it.itemTitle.contains("Madagascar", ignoreCase = true) || it.itemTitle.contains("Dragon", ignoreCase = true) || it.itemTitle.contains("DreamWorks", ignoreCase = true) }
                categories.add(Category(name = "DreamWorks", list = dreamworks.ifEmpty { kidsItems.shuffled().take(8) }))

                val blueSky = kidsItems.filter { it.itemTitle.contains("Ice Age", ignoreCase = true) || it.itemTitle.contains("Rio", ignoreCase = true) || it.itemTitle.contains("Ferdinand", ignoreCase = true) || it.itemTitle.contains("Robots", ignoreCase = true) }
                categories.add(Category(name = "Blue Sky Studios", list = blueSky.ifEmpty { kidsItems.shuffled().take(8) }))

                val illumination = kidsItems.filter { it.itemTitle.contains("Despicable", ignoreCase = true) || it.itemTitle.contains("Minion", ignoreCase = true) || it.itemTitle.contains("Sing", ignoreCase = true) || it.itemTitle.contains("Pets", ignoreCase = true) || it.itemTitle.contains("Mario", ignoreCase = true) }
                categories.add(Category(name = "Illumination", list = illumination.ifEmpty { kidsItems.shuffled().take(8) }))

                val disneyClassics = kidsItems.filter { it.itemTitle.contains("Lion", ignoreCase = true) || it.itemTitle.contains("Aladdin", ignoreCase = true) || it.itemTitle.contains("Frozen", ignoreCase = true) || it.itemTitle.contains("Moana", ignoreCase = true) || it.itemTitle.contains("Encanto", ignoreCase = true) || it.itemTitle.contains("Disney", ignoreCase = true) }
                categories.add(Category(name = "Disney's Animated Classics", list = disneyClassics.ifEmpty { kidsItems.shuffled().take(10) }))

                val toys = kidsItems.filter { it.itemTitle.contains("Toy", ignoreCase = true) || it.itemTitle.contains("Lego", ignoreCase = true) || it.itemTitle.contains("Barbie", ignoreCase = true) }
                categories.add(Category(name = "Toys", list = toys.ifEmpty { kidsItems.shuffled().take(8) }))

                val panda = kidsItems.filter { it.itemTitle.contains("Panda", ignoreCase = true) || it.itemTitle.contains("Kung Fu", ignoreCase = true) }
                categories.add(Category(name = "Kung Fu Panda", list = panda.ifEmpty { kidsItems.shuffled().take(6) }))

                val cars = kidsItems.filter { it.itemTitle.contains("Cars", ignoreCase = true) || it.itemTitle.contains("McQueen", ignoreCase = true) || it.itemTitle.contains("Planes", ignoreCase = true) }
                categories.add(Category(name = "Cars", list = cars.ifEmpty { kidsItems.shuffled().take(6) }))

                val frozen = kidsItems.filter { it.itemTitle.contains("Frozen", ignoreCase = true) || it.itemTitle.contains("Olaf", ignoreCase = true) }
                categories.add(Category(name = "Frozen", list = frozen.ifEmpty { kidsItems.shuffled().take(6) }))

                val minions = kidsItems.filter { it.itemTitle.contains("Minion", ignoreCase = true) || it.itemTitle.contains("Despicable", ignoreCase = true) }
                categories.add(Category(name = "Minions", list = minions.ifEmpty { kidsItems.shuffled().take(6) }))

                val peppa = kidsItems.filter { it.itemTitle.contains("Peppa", ignoreCase = true) || it.itemTitle.contains("Pig", ignoreCase = true) }
                categories.add(Category(name = "Peppa Pig", list = peppa.ifEmpty { kidsItems.shuffled().take(6) }))
            }

            val eduResp = eduDeferred.await()
            val eduItems = parseSubjects(eduResp?.data?.items ?: eduResp?.data?.list)
            if (eduItems.isNotEmpty()) {
                categories.add(Category(name = "Documentary Shows", list = eduItems))
            }
        } catch (e: Exception) {
            Log.e("GengaProvider", "Error fetching home categories: ${e.message}")
        }

        categories
    }

    override suspend fun search(
        query: String,
        page: Int,
        filters: SearchFilters?
    ): List<AppAdapter.Item> {
        ensureServerRunning()
        val searchResponse = try {
            api.search(query, page)
        } catch (e: Exception) {
            Log.e("GengaProvider", "Search error: ${e.message}")
            return emptyList()
        }

        val items = searchResponse.data?.items ?: searchResponse.data?.list ?: emptyList()
        return parseSubjects(items)
    }

    suspend fun getCategory(category: String, page: Int = 1): List<AppAdapter.Item> {
        ensureServerRunning()
        val response = try { api.getCategory(category, page) } catch (_: Exception) { null }
        val items = response?.data?.items ?: response?.data?.list ?: emptyList()
        return parseSubjects(items)
    }

    override suspend fun getMovies(page: Int): List<Movie> {
        ensureServerRunning()
        val response = try { api.getCategory("movies", page) } catch (_: Exception) { null }
        val items = response?.data?.items ?: response?.data?.list ?: emptyList()
        return parseSubjects(items).filterIsInstance<Movie>()
    }

    override suspend fun getTvShows(page: Int): List<TvShow> {
        ensureServerRunning()
        val westernResponse = try { api.getCategory("western", page) } catch (_: Exception) { null }
        val westernItems = westernResponse?.data?.items ?: westernResponse?.data?.list ?: emptyList()
        val tvShows = parseSubjects(westernItems).filterIsInstance<TvShow>()
        if (tvShows.isNotEmpty()) return tvShows

        val response = try { api.getCategory("anime", page) } catch (_: Exception) { null }
        val items = response?.data?.items ?: response?.data?.list ?: emptyList()
        return parseSubjects(items).filterIsInstance<TvShow>()
    }

    override suspend fun getMovie(id: String): Movie {
        ensureServerRunning()
        val detailResponse = try {
            api.getDetail(id)
        } catch (e: Exception) {
            throw IllegalStateException("Movie not found on Genga: $id", e)
        }
        val subject = detailResponse.data ?: throw IllegalStateException("Movie not found: $id")
        return Movie(
            id = subject.id,
            title = subject.name,
            poster = subject.poster,
            banner = subject.poster,
            overview = subject.description,
            rating = subject.rating?.toDoubleOrNull(),
            released = subject.year,
        )
    }

    override suspend fun getTvShow(id: String): TvShow {
        ensureServerRunning()
        val detailResponse = try {
            api.getDetail(id)
        } catch (e: Exception) {
            throw IllegalStateException("TvShow not found on Genga: $id", e)
        }
        val subject = detailResponse.data ?: throw IllegalStateException("TvShow not found: $id")

        val episodesResp = try {
            api.getEpisodes(subject.id)
        } catch (_: Exception) {
            null
        }

        val fetchedSeasons = episodesResp?.data?.seasons ?: emptyList()

        var seasons = if (fetchedSeasons.isNotEmpty()) {
            fetchedSeasons.map { sInfo ->
                val epList = sInfo.episodeList ?: emptyList()
                val seasonPoster = sInfo.poster.takeIf { !it.isNullOrEmpty() } ?: subject.poster
                val seasonObj = com.nexastream.app.models.Season(
                    id = "${subject.id}|${sInfo.seasonNumber}",
                    number = sInfo.seasonNumber,
                    title = "Season ${sInfo.seasonNumber}",
                    poster = seasonPoster,
                )
                seasonObj.episodes = epList.map { ep ->
                    val epNum = ep.episodeNumberInt
                    val epPoster = ep.poster.takeIf { !it.isNullOrEmpty() } ?: seasonPoster
                    Episode(
                        id = "${subject.id}|${sInfo.seasonNumber}|$epNum",
                        number = epNum,
                        title = ep.title?.ifEmpty { "Episode $epNum" } ?: "Episode $epNum",
                        poster = epPoster,
                        season = seasonObj,
                    )
                }
                seasonObj
            }
        } else {
            val fallbackSeasonList = detailResponse.seasonList ?: emptyList()
            fallbackSeasonList.map { sInfo ->
                val epList = sInfo.episodeList ?: emptyList()
                val seasonPoster = sInfo.poster.takeIf { !it.isNullOrEmpty() } ?: subject.poster
                val seasonObj = com.nexastream.app.models.Season(
                    id = "${subject.id}|${sInfo.seasonNumber}",
                    number = sInfo.seasonNumber,
                    title = "Season ${sInfo.seasonNumber}",
                    poster = seasonPoster,
                )
                seasonObj.episodes = epList.map { ep ->
                    val epNum = ep.episodeNumberInt
                    val epPoster = ep.poster.takeIf { !it.isNullOrEmpty() } ?: seasonPoster
                    Episode(
                        id = "${subject.id}|${sInfo.seasonNumber}|$epNum",
                        number = epNum,
                        title = ep.title?.ifEmpty { "Episode $epNum" } ?: "Episode $epNum",
                        poster = epPoster,
                        season = seasonObj,
                    )
                }
                seasonObj
            }
        }

        val totalEpisodes = seasons.sumOf { it.episodes.size }
        if (totalEpisodes == 0) {
            val fallbackSeason = com.nexastream.app.models.Season(
                id = "${subject.id}|1",
                number = 1,
                title = "Season 1",
                poster = subject.poster,
            )
            fallbackSeason.episodes = listOf(
                Episode(
                    id = "${subject.id}|1|1",
                    number = 1,
                    title = "Episode 1",
                    poster = subject.poster,
                    season = fallbackSeason,
                )
            )
            seasons = listOf(fallbackSeason)
        }

        return TvShow(
            id = subject.id,
            title = subject.name,
            poster = subject.poster,
            banner = subject.poster,
            overview = subject.description,
            rating = subject.rating?.toDoubleOrNull(),
            released = subject.year,
            seasons = seasons,
        )
    }

    override suspend fun getEpisodesBySeason(seasonId: String): List<Episode> {
        ensureServerRunning()
        val parts = seasonId.split("|")
        val seriesId = parts.getOrNull(0) ?: seasonId
        val seasonNum = parts.getOrNull(1)?.toIntOrNull() ?: 1

        val episodesResp = try {
            api.getEpisodes(seriesId)
        } catch (_: Exception) {
            null
        }

        val seasons = episodesResp?.data?.seasons
        if (!seasons.isNullOrEmpty()) {
            val season = seasons.find { it.seasonNumber == seasonNum } ?: seasons.first()
            val epList = season.episodeList ?: emptyList()
            val seasonPoster = season.poster.takeIf { !it.isNullOrEmpty() }
            val seasonObj = com.nexastream.app.models.Season(
                id = "$seriesId|${season.seasonNumber}",
                number = season.seasonNumber,
                title = "Season ${season.seasonNumber}",
                poster = seasonPoster,
            )
            return epList.map { ep ->
                val epNum = ep.episodeNumberInt
                val epPoster = ep.poster.takeIf { !it.isNullOrEmpty() } ?: seasonPoster
                Episode(
                    id = "$seriesId|${season.seasonNumber}|$epNum",
                    title = ep.title?.ifEmpty { "Episode $epNum" } ?: "Episode $epNum",
                    number = epNum,
                    poster = epPoster,
                    season = seasonObj,
                )
            }
        }
        return emptyList()
    }

    override suspend fun getGenre(id: String, page: Int): Genre {
        return Genre(id = id, name = id, shows = emptyList())
    }

    override suspend fun getPeople(id: String, page: Int): People {
        return People(id = id, name = id)
    }

    override suspend fun getServers(id: String, videoType: Video.Type): List<Video.Server> {
        return extractor.servers(videoType)
    }

    override suspend fun getVideo(server: Video.Server): Video {
        return extractor.extract(server.src)
    }
}
