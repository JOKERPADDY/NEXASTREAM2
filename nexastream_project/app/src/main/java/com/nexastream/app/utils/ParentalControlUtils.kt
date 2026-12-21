package com.nexastream.app.utils

import com.nexastream.app.adapters.AppAdapter
import com.nexastream.app.models.Category
import com.nexastream.app.models.Episode
import com.nexastream.app.models.Genre
import com.nexastream.app.models.Movie
import com.nexastream.app.models.People
import com.nexastream.app.models.Provider as ModelProvider
import com.nexastream.app.models.Show
import com.nexastream.app.models.TvShow
import com.nexastream.app.models.SportMatch
import com.nexastream.app.providers.Provider
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.text.Normalizer
import java.util.Locale

object ParentalControlUtils {

    /**
     * Checks whether Parental Control or Family Mode is active.
     */
    fun isParentalControlOrFamilyActive(): Boolean {
        return UserPreferences.familyMode || UserPreferences.isParentalControlActive
    }

    /**
     * Filters a list of categories to remove mature categories or mature items within categories.
     */
    suspend fun filterCategories(categories: List<Category>): List<Category> {
        if (!isParentalControlOrFamilyActive()) return categories

        return categories.mapNotNull { category ->
            // If category title itself indicates adult/mature content, filter out the entire category
            if (isMatureText(category.name)) {
                return@mapNotNull null
            }

            val filteredItems = filterItems(category.list)
            if (filteredItems.isEmpty()) {
                null
            } else {
                category.copy(list = filteredItems).also { filteredCategory ->
                    filteredCategory.selectedIndex = category.selectedIndex
                        .coerceAtMost(filteredItems.lastIndex.coerceAtLeast(0))
                    filteredCategory.itemSpacing = category.itemSpacing
                }
            }
        }
    }

    suspend fun filterShows(shows: List<Show>): List<Show> {
        return filterItems(shows)
    }

    /**
     * Filters any list of AppAdapter.Item elements based on Family Mode and age ratings.
     */
    suspend fun <T : AppAdapter.Item> filterItems(items: List<T>): List<T> {
        if (!isParentalControlOrFamilyActive()) return items

        return coroutineScope {
            val visibility = items.map { item ->
                async { filterItem(item) != null }
            }.awaitAll()

            items.filterIndexed { index, _ -> visibility[index] }
        }
    }

    /**
     * Checks if a provider is a mature/adult provider (e.g., AfterDark) that should be hidden in Family Mode.
     */
    fun isMatureProvider(provider: Provider): Boolean {
        if (provider.name.equals("AfterDark", ignoreCase = true)) return true
        return isMatureText(provider.name) || isMatureText(provider.baseUrl)
    }

    private suspend fun filterItem(item: AppAdapter.Item): AppAdapter.Item? {
        if (!isParentalControlOrFamilyActive()) return item

        // Always remove mature/adult content when family mode or parental control is active
        if (isMatureContent(item)) return null

        // Age rating check for movies, TV shows, and episodes if parental control age limit is set
        val pcActive = UserPreferences.isParentalControlActive
        if (pcActive) {
            return when (item) {
                is Movie -> item.takeIf { isAllowedMovie(it) }
                is TvShow -> item.takeIf { isAllowedTvShow(it) }
                is Episode -> item.takeIf { isAllowedEpisode(it) }
                else -> item
            }
        }

        return item
    }

    private suspend fun isAllowedMovie(movie: Movie): Boolean {
        val maxAge = UserPreferences.parentalControlMaxAge ?: return true
        val ageRating = resolveMovieAgeRating(movie) ?: return false
        return ageRating <= maxAge
    }

    private suspend fun isAllowedTvShow(tvShow: TvShow): Boolean {
        val maxAge = UserPreferences.parentalControlMaxAge ?: return true
        val ageRating = resolveTvShowAgeRating(tvShow) ?: return false
        return ageRating <= maxAge
    }

    private suspend fun isAllowedEpisode(episode: Episode): Boolean {
        val tvShow = episode.tvShow ?: return false
        return isAllowedTvShow(tvShow)
    }

    private suspend fun resolveMovieAgeRating(movie: Movie): Int? {
        val provider = resolveProvider(movie.providerName)
        val providerLanguage = provider?.language ?: UserPreferences.currentProvider?.language
        return TmdbUtils.getMovieAgeRating(movie.title, extractYear(movie), providerLanguage)
    }

    private suspend fun resolveTvShowAgeRating(tvShow: TvShow): Int? {
        val provider = resolveProvider(tvShow.providerName)
        val providerLanguage = provider?.language ?: UserPreferences.currentProvider?.language
        return TmdbUtils.getTvShowAgeRating(tvShow.title, extractYear(tvShow), providerLanguage)
    }

    private fun extractYear(movie: Movie): Int? = movie.released?.get(java.util.Calendar.YEAR)

    private fun extractYear(tvShow: TvShow): Int? = tvShow.released?.get(java.util.Calendar.YEAR)

    private fun resolveProvider(providerName: String?): Provider? {
        if (providerName.isNullOrBlank()) return UserPreferences.currentProvider
        return UserPreferences.currentProvider
    }

    // Comprehensive list of standalone mature word tokens
    private val MATURE_WORD_TOKENS = setOf(
        "nude", "nudes", "nudity", "naked", "bare", "topless", "bottomless", "undressed", "unclad",
        "stripper", "stripping", "striptease", "strip", "burlesque", "cabaret",
        "erotic", "erotica", "erotique", "erotisme", "eroticism", "sensual", "sensuality",
        "porn", "porno", "pornography", "pornolab", "pornhub", "xvideos", "xnxx", "xhamster",
        "youporn", "redtube", "spankbang", "brazzers", "bangbros", "naughtyamerica",
        "sex", "sexe", "sexy", "sexual", "sexuality", "sexuel", "sexuelle", "sextape",
        "xxx", "xrated", "18+", "18plus", "over18", "adult", "adults", "adultes",
        "hentai", "ecchi", "smut", "doujin", "doujinshi", "ahegao", "yaoi", "yuri", "lewd", "hanime",
        "playboy", "penthouse", "hustler", "afterdark", "nightlife",
        "camgirl", "camboy", "webcam", "onlyfans", "fansly",
        "bdsm", "fetish", "bondage", "sadomasochism", "mistress", "escort", "courtesan",
        "brothel", "prostitute", "prostitution", "hooker",
        "milf", "dilf", "stepmom", "stepsister", "stepdaughter", "incest",
        "orgasm", "orgy", "threesome", "swingers", "swinger", "voyeur", "voyeurism",
        "exhibitionist", "exhibitionism", "softcore", "hardcore", "uncensored", "unrated",
        "boobs", "tits", "breasts", "cleavage", "booty", "babe", "babes",
        "lust", "carnal", "desire", "kinky", "taboo", "intercourse", "seduced", "seduction",
        "naughty", "busty", "provocative", "vivamax", "tbonx", "vivaone", "vivaplus", "hubaran", "seksi", "pantasya"
    )

    // Mature phrases matched as substrings in normalized text
    private val MATURE_PHRASES = listOf(
        "after dark", "afterdark", "adult content", "adult movie", "adult show",
        "adult series", "adult video", "adult film", "adult entertainment", "adult iptv",
        "graphic nudity", "explicit content", "explicit scenes", "over 18", "18 +",
        "18 plus", "x rated", "sex tape", "soft core", "hard core", "strip tease",
        "skinny dip", "skinny dipping", "nude girl", "nude model", "nude beach",
        "nude card", "nude photo", "nude pic", "hot model", "x-rated",
        "vivamax", "viva max", "viva-max", "viva original", "vivamax original",
        "viva movie", "vivamax movie", "viva films", "viva communications",
        "vivaone", "vivaplus", "tbonx", "pinoy erotic", "pinoy adult", "filipino erotic",
        "filipino adult", "sexy drama", "erotic thriller", "erotic drama", "erotic romance",
        "city girl"
    )

    /**
     * Normalizes text by lowercasing and removing accent diacritics.
     */
    private fun normalizeText(text: String): String {
        if (text.isBlank()) return ""
        val lower = text.lowercase(Locale.ROOT)
        return Normalizer.normalize(lower, Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
    }

    /**
     * Checks if a string contains mature/adult/nude keywords or phrases.
     */
    fun isMatureText(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        val normalized = normalizeText(text)

        // 1. Check multi-word phrase matches
        for (phrase in MATURE_PHRASES) {
            if (normalized.contains(phrase)) return true
        }

        // 2. Extract word tokens cleaned of non-alphanumeric (keeping '+' for 18+)
        val cleaned = normalized.replace(Regex("[^a-z0-9+]"), " ")
        val tokens = cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }

        for (token in tokens) {
            if (MATURE_WORD_TOKENS.contains(token)) {
                return true
            }
        }

        // 3. Check obfuscated no-space matches (e.g. n-u-d-e -> nude, a-d-u-l-t -> adult)
        val noSpace = normalized.replace(Regex("[^a-z0-9+]"), "")
        if (noSpace.contains("nude") || noSpace.contains("nudity") ||
            noSpace.contains("erotic") || noSpace.contains("hentai") ||
            noSpace.contains("afterdark") || noSpace.contains("porno") ||
            noSpace.contains("pornography") || noSpace.contains("xxx") ||
            noSpace.contains("vivamax") || noSpace.contains("tbonx") ||
            noSpace.contains("vivaone") || noSpace.contains("vivaplus")) {
            return true
        }

        return false
    }

    /**
     * Inspects any AppAdapter.Item to determine if it represents mature/nude/adult content.
     */
    fun isMatureContent(item: AppAdapter.Item): Boolean {
        val titlesToTest = mutableListOf<String>()
        val overviewToTest = mutableListOf<String>()
        val genreNames = mutableListOf<String>()
        val imageToTest = mutableListOf<String>()

        when (item) {
            is Movie -> {
                titlesToTest.add(item.title)
                item.overview?.let { overviewToTest.add(it) }
                genreNames.addAll(item.genres.map { it.name })
                item.poster?.let { imageToTest.add(it) }
                item.banner?.let { imageToTest.add(it) }
                item.providerName?.let { titlesToTest.add(it) }
                titlesToTest.add(item.id)
            }
            is TvShow -> {
                titlesToTest.add(item.title)
                item.overview?.let { overviewToTest.add(it) }
                genreNames.addAll(item.genres.map { it.name })
                item.poster?.let { imageToTest.add(it) }
                item.banner?.let { imageToTest.add(it) }
                item.providerName?.let { titlesToTest.add(it) }
                titlesToTest.add(item.id)
            }
            is Episode -> {
                item.title?.let { titlesToTest.add(it) }
                item.overview?.let { overviewToTest.add(it) }
                item.tvShow?.genres?.map { it.name }?.let { genreNames.addAll(it) }
                item.tvShow?.title?.let { titlesToTest.add(it) }
                item.poster?.let { imageToTest.add(it) }
            }
            is Category -> {
                titlesToTest.add(item.name)
                if (item.list.any { isMatureContent(it) }) return true
            }
            is Genre -> {
                titlesToTest.add(item.name)
                titlesToTest.add(item.id)
            }
            is People -> {
                titlesToTest.add(item.name)
            }
            is ModelProvider -> {
                titlesToTest.add(item.name)
            }
            is SportMatch -> {
                titlesToTest.add(item.title)
                titlesToTest.add(item.league)
                titlesToTest.add(item.sport)
                titlesToTest.add(item.homeTeam)
                titlesToTest.add(item.awayTeam)
                item.poster?.let { imageToTest.add(it) }
            }
            is Show -> {
                titlesToTest.add(item.title)
                item.overview?.let { overviewToTest.add(it) }
                item.poster?.let { imageToTest.add(it) }
                item.banner?.let { imageToTest.add(it) }
            }
            else -> {
                titlesToTest.add(item.toString())
            }
        }

        // Check genre names
        for (genre in genreNames) {
            if (isMatureText(genre)) return true
        }

        // Check titles
        for (t in titlesToTest) {
            if (isMatureText(t)) return true
        }

        // Check overviews
        for (o in overviewToTest) {
            if (isMatureText(o)) return true
        }

        // Check image URLs / filenames
        for (img in imageToTest) {
            if (isMatureText(img)) return true
        }

        return false
    }
}

