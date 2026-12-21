package com.nexastream.app.fragments.home

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.app.AlertDialog
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import com.nexastream.app.activities.main.MainViewModel
import com.nexastream.app.utils.GitHub
import androidx.lifecycle.flowWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions
import com.nexastream.app.R
import com.nexastream.app.adapters.AppAdapter
import com.nexastream.app.database.AppDatabase
import com.nexastream.app.databinding.FragmentHomeTvBinding
import com.nexastream.app.models.Category
import com.nexastream.app.models.Episode
import com.nexastream.app.models.Movie
import com.nexastream.app.models.SportMatch
import com.nexastream.app.models.TvShow
import com.nexastream.app.models.isLiveMatch
import com.nexastream.app.providers.NexaHomeProvider
import com.nexastream.app.repositories.HomeRepository
import com.nexastream.app.utils.CacheUtils
import com.nexastream.app.utils.LoggingUtils
import com.nexastream.app.utils.setupFocusUpToTopNav
import com.nexastream.app.utils.UserPreferences
import com.nexastream.app.utils.activityViewModelsFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.core.view.isVisible

class HomeTvFragment : Fragment() {

    private var hasAutoCleared409: Boolean = false

    private var _binding: FragmentHomeTvBinding? = null
    private val binding get() = _binding!!

    private val viewModel by activityViewModelsFactory {
        val appCtx = requireActivity().applicationContext
        val db = AppDatabase.getInstance(appCtx)
        HomeViewModel(
            db,
            HomeRepository(appCtx, db)
        )
    }
    private val mainViewModel: MainViewModel by activityViewModels()

    private val appAdapter = AppAdapter()

    private val swiperHandler = Handler(Looper.getMainLooper())
    private var isBackgroundPinned = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentHomeTvBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onResume() {
        super.onResume()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        initializeHome()

        setupUpdateBanner()

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.state.flowWithLifecycle(viewLifecycleOwner.lifecycle, Lifecycle.State.STARTED).collect { state ->
                when (state) {
                    HomeViewModel.State.Loading -> {
                        if (appAdapter.items.isEmpty()) {
                            binding.isLoading.apply {
                                root.alpha = 1f
                                root.visibility = View.VISIBLE
                                pbIsLoading.visibility = View.VISIBLE
                                tvIsLoadingMessage.apply {
                                    text = getString(R.string.home_loading_message)
                                    visibility = View.VISIBLE
                                }
                                gIsLoadingRetry.visibility = View.GONE
                            }
                        }
                    }
                    is HomeViewModel.State.SuccessLoading -> {
                        val shouldFocusHome = appAdapter.items.isEmpty()
                        displayHome(state.categories)
                        binding.vgvHome.visibility = View.VISIBLE
                        binding.isLoading.root.visibility = View.GONE
                        binding.isLoading.tvIsLoadingMessage.visibility = View.GONE
                        if (shouldFocusHome) {
                            binding.vgvHome.post { _binding?.vgvHome?.requestFocus() }
                        }
                    }
                    is HomeViewModel.State.FailedLoading -> {
                        val code = (state.error as? retrofit2.HttpException)?.code()
                        if (code == 409 && !hasAutoCleared409) {
                            hasAutoCleared409 = true
                            CacheUtils.clearAppCache(requireContext())
                            Toast.makeText(requireContext(), getString(R.string.clear_cache_done_409), Toast.LENGTH_SHORT).show()
                            viewModel.getHome()
                            return@collect
                        }
                        binding.isLoading.apply {
                            root.visibility = View.VISIBLE
                            pbIsLoading.visibility = View.GONE
                            tvIsLoadingMessage.visibility = View.GONE
                            tvIsLoadingError.text = getString(R.string.home_loading_error_message)
                            gIsLoadingRetry.visibility = View.VISIBLE
                            btnIsLoadingRetry.setOnClickListener { viewModel.getHome() }
                            btnIsLoadingClearCache.setOnClickListener {
                                CacheUtils.clearAppCache(requireContext())
                                Toast.makeText(requireContext(), getString(R.string.clear_cache_done), Toast.LENGTH_SHORT).show()
                                viewModel.getHome()
                            }
                            btnIsLoadingErrorDetails.setOnClickListener {
                                LoggingUtils.showErrorDialog(requireContext(), state.error)
                            }
                            binding.vgvHome.visibility = View.GONE
                            btnIsLoadingRetry.post { btnIsLoadingRetry.requestFocus() }
                        }
                    }
                }
            }
        }
    }
    
    override fun onStart() {
        super.onStart()
        // Riavvia il carosello se i dati sono già stati caricati e il fragment è visibile
        appAdapter.items
            .filterIsInstance<Category>()
            .firstOrNull { it.name == Category.FEATURED }
            ?.let {
                resetSwiperSchedule()
            }
    }

    override fun onStop() {
        super.onStop()
        swiperHandler.removeCallbacksAndMessages(null)
    }

    override fun onDestroyView() {
        appAdapter.onSaveInstanceState(binding.vgvHome)
        binding.vgvHome.adapter = null
        _binding = null
        super.onDestroyView()
    }


    private fun setupUpdateBanner() {
        binding.btnUpdateBannerClose.setOnClickListener {
            binding.cvUpdateBanner.isVisible = false
        }

        viewLifecycleOwner.lifecycleScope.launch {
            mainViewModel.state.flowWithLifecycle(viewLifecycleOwner.lifecycle, Lifecycle.State.STARTED).collect { state ->
                when (state) {
                    is MainViewModel.State.SuccessCheckingUpdate -> {
                        binding.cvUpdateBanner.isVisible = true
                        binding.tvUpdateBannerMessage.text = "Version v${state.updateInfo.versionName} is available."
                        binding.btnUpdateBannerInstall.setOnClickListener {
                            mainViewModel.downloadUpdate(requireContext(), state.updateInfo.apkUrl)
                        }
                    }
                    is MainViewModel.State.DownloadingUpdate -> {
                        binding.btnUpdateBannerInstall.isEnabled = false
                        binding.btnUpdateBannerInstall.text = "Downloading (${state.progress}%)..."
                    }
                    is MainViewModel.State.SuccessDownloadingUpdate -> {
                        mainViewModel.installUpdate(requireContext(), state.apk)
                        binding.btnUpdateBannerInstall.text = "Installing..."
                    }
                    is MainViewModel.State.FailedUpdate -> {
                        binding.btnUpdateBannerInstall.isEnabled = true
                        binding.btnUpdateBannerInstall.text = getString(R.string.update)
                    }
                    else -> {}
                }
            }
        }
    }

    private var swiperHasLastFocus: Boolean = false
    fun updateBackground(uri: String?, swiperHasFocus: Boolean? = false) {
        // Disabled full-screen dynamic backdrop for clean dark theme & max TV scrolling performance
    }

    fun pinBackground(uri: String?) {
        // Disabled full-screen dynamic backdrop for clean dark theme
    }

    fun releasePinnedBackground() {
        // Disabled full-screen dynamic backdrop for clean dark theme
    }

    private fun initializeHome() {
        binding.btnHomeEditMode.setOnClickListener {
            appAdapter.isEditMode = !appAdapter.isEditMode
            binding.llHomeEditActions.isVisible = appAdapter.isEditMode
            binding.btnHomeEditMode.isVisible = !appAdapter.isEditMode
            
            if (appAdapter.isEditMode) {
                binding.btnHomeDeleteSelected.requestFocus()
            }
        }

        binding.btnHomeDeleteSelected.setOnClickListener {
            val selectedItems = appAdapter.items
                .filterIsInstance<Category>()
                .flatMap { it.list }
                .filter { it.isSelected }
            
            if (selectedItems.isEmpty()) return@setOnClickListener

            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                val database = AppDatabase.getInstance(requireContext().applicationContext)
                selectedItems.forEach { item ->
                    when (item) {
                        is Movie -> database.movieDao().delete(item)
                        is TvShow -> database.tvShowDao().delete(item)
                        is Episode -> database.episodeDao().delete(item)
                    }
                }
                withContext(Dispatchers.Main) {
                    appAdapter.isEditMode = false
                    binding.llHomeEditActions.isVisible = false
                    binding.btnHomeEditMode.isVisible = true
                    viewModel.getHome()
                }
            }
        }

        binding.btnHomeClearAll.setOnClickListener {
            AlertDialog.Builder(requireContext())
                .setTitle(R.string.clear_all)
                .setMessage("Are you sure you want to clear all history and favorites?")
                .setPositiveButton(android.R.string.ok) { dialog, _ ->
                    viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                        val database = AppDatabase.getInstance(requireContext().applicationContext)
                        database.movieDao().deleteAll()
                        database.tvShowDao().deleteAll()
                        database.episodeDao().deleteAll()
                        withContext(Dispatchers.Main) {
                            appAdapter.isEditMode = false
                            binding.llHomeEditActions.isVisible = false
                            binding.btnHomeEditMode.isVisible = true
                            viewModel.getHome()
                            dialog.dismiss()
                        }
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        binding.vgvHome.apply {
            setupFocusUpToTopNav(activity)
            adapter = appAdapter.apply {
                stateRestorationPolicy = RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY
                onMovieClickListener = { movie ->
                    findNavController().navigate(
                        HomeTvFragmentDirections.actionHomeToMovie(id = movie.id)
                    )
                }
                onTvShowClickListener = { tvShow ->
                    findNavController().navigate(
                        HomeTvFragmentDirections.actionHomeToTvShow(
                            id = tvShow.id,
                            poster = tvShow.poster,
                            banner = tvShow.banner
                        )
                    )
                }
                onViewAllClickListener = { category ->
                    val (genreId, genreName) = if (UserPreferences.currentProvider === com.nexastream.app.providers.StreamsProvider) {
                        com.nexastream.app.providers.StreamsProvider.viewAllRoute(category.name)
                    } else when (category.name) {
                        "CDN Live Channels", "Livestream", "Live Channels" -> "cdn_all_channels" to "CDN Live TV"
                        "Live Sports (CDN)", "Live Sports" -> "cdn_sports" to "Live Sports"
                        "Latest Movies" -> "latest_movies" to category.name
                        "All Cinema", "At Cinema" -> "all_cinema" to category.name
                        "New Season and Episode", "New Season & Episode" -> "new_season_tv" to category.name
                        
                        "Netflix Movies" -> "tmdb_watch_provider_movies_8" to category.name
                        "Disney+ Movies", "Disney+" -> "tmdb_watch_provider_movies_337" to category.name
                        "Paramount+ Movies", "Paramount+" -> "tmdb_watch_provider_movies_531" to category.name
                        
                        "Netflix Series" -> "tmdb_network_tv_213" to category.name
                        "Prime Video Series", "Prime Video" -> "tmdb_network_tv_1024" to category.name
                        "Disney+ Series" -> "tmdb_network_tv_2739" to category.name
                        "Max Series", "Max" -> "tmdb_network_tv_49" to category.name
                        "Paramount+ Series" -> "tmdb_network_tv_4330" to category.name
                        "Apple TV Series", "Apple TV" -> "tmdb_network_tv_2552" to category.name
                        "Hulu Series", "Hulu" -> "tmdb_network_tv_453" to category.name

                        "Action Movies" -> "tmdb_movies_genre_28" to category.name
                        "Crime Movies" -> "tmdb_movies_genre_80" to category.name
                        "Drama Movies" -> "tmdb_movies_genre_18" to category.name
                        "Adventure Movies" -> "tmdb_movies_genre_12" to category.name
                        "Comedy Movies" -> "tmdb_movies_genre_35" to category.name
                        "Thriller Movies" -> "tmdb_movies_genre_53" to category.name
                        "Romance Movies" -> "tmdb_movies_genre_10749" to category.name
                        "Sci-Fi Movies" -> "tmdb_movies_genre_878" to category.name
                        "Documentary Movies" -> "tmdb_movies_genre_99" to category.name
                        "Horror Movies" -> "tmdb_movies_genre_27" to category.name
                        "Fantasy Movies" -> "tmdb_movies_genre_14" to category.name
                        "Family Movies" -> "tmdb_movies_genre_10751" to category.name
                        "History Movies" -> "tmdb_movies_genre_36" to category.name
                        "Mystery Movies" -> "tmdb_movies_genre_9648" to category.name
                        "War Movies" -> "tmdb_movies_genre_10752" to category.name
                        "Western Movies" -> "tmdb_movies_genre_37" to category.name
                        "Teen Romance Movies" -> "teen_romance_movies" to category.name
                        "Biography Movies" -> "biography_movies" to category.name
                        "Sport Movies" -> "sport_movies" to category.name
                        "All Movies" -> "tmdb_movies_popular" to category.name
                        "Trending Movies" -> "tmdb_movies_popular" to category.name

                        "Action & Adventure Series" -> "tmdb_tv_genre_10759" to category.name
                        "Comedy Series" -> "tmdb_tv_genre_35" to category.name
                        "Crime Series" -> "tmdb_tv_genre_80" to category.name
                        "Documentary Series" -> "tmdb_tv_genre_99" to category.name
                        "Drama Series" -> "tmdb_tv_genre_18" to category.name
                        "Family Series" -> "tmdb_tv_genre_10751" to category.name
                        "Sci-Fi & Fantasy Series" -> "tmdb_tv_genre_10765" to category.name
                        "History Series" -> "tmdb_tv_genre_36" to category.name
                        "Horror Series" -> "tmdb_tv_genre_27" to category.name
                        "Mystery Series" -> "tmdb_tv_genre_9648" to category.name
                        "Romance Series" -> "tmdb_tv_genre_10749" to category.name
                        "Thriller Series" -> "tmdb_tv_genre_53" to category.name
                        "War & Politics Series" -> "tmdb_tv_genre_10768" to category.name
                        "Reality TV", "Reality Series" -> "tmdb_tv_genre_10764" to category.name
                        "Western Series" -> "tmdb_tv_genre_37" to category.name
                        "Teen Romance Series", "Teen Romance", "Trending Teen Romance" -> "teen_romance_series" to category.name
                        "Biography Series" -> "biography_series" to category.name
                        "Sport Series" -> "sport_series" to category.name
                        "Top Rated TV Shows", "Top Rated TV Show" -> "tmdb_tv_top_rated" to category.name
                        "All TV Shows" -> "tmdb_tv_popular" to category.name
                        "Trending Series" -> "tmdb_tv_popular" to category.name

                        "STREAMS Kids", "Kids" -> "streams_kids" to "Kids"
                        "Kids & Family" -> "tmdb_kids_family" to category.name
                        "Cartoon Movies", "CartoonMovies" -> "streams_cartoon_movies" to category.name
                        "Cartoon Series" -> "streams_cartoon_series" to category.name
                        "Baby" -> "tmdb_keyword_10229" to category.name
                        "Age 2-6" -> "tmdb_kids_family" to category.name
                        "Pixar", "Pixar Studio" -> "streams_pixar" to category.name
                        "DreamWorks", "DreamWorks Studio" -> "streams_dreamworks" to category.name
                        "Blue Sky Studios", "BlueSky Studios", "Bluesky Studios" -> "tmdb_studio_10378" to category.name
                        "Illumination", "Illumination Studio" -> "streams_illumination" to category.name
                        "Toys" -> "tmdb_keyword_11134" to category.name
                        "Kung Fu Panda" -> "streams_kung_fu_panda" to category.name
                        "Cars" -> "streams_cars" to category.name
                        "Frozen" -> "streams_frozen" to category.name
                        "Minions" -> "streams_minions" to category.name
                        "Peppa Pig" -> "search_Peppa Pig" to category.name

                        "STREAMS Anime", "Anime" -> "streams_anime" to "Anime"
                        "Anime Universe" -> "tmdb_anime_universe" to category.name
                        "Anime Movies" -> "streams_anime_movies" to category.name
                        "Japanese Anime" -> "streams_japanese_anime" to category.name
                        "European & American Anime", "American Anime", "Western Anime" -> "streams_western_anime" to category.name
                        "Age 7-12" -> "tmdb_anime_age_7_12" to category.name
                        "Dragon Ball" -> "streams_dragon_ball" to category.name
                        "Naruto" -> "streams_naruto" to category.name
                        "One Piece" -> "streams_one_piece" to category.name

                        "Movies Banner" -> "tmdb_movies_popular" to "Movies"
                        "Series Banner" -> "tmdb_tv_popular" to "Series"
                        "Kids Banner" -> "tmdb_kids_family" to "Kids & Family"
                        "Anime Banner" -> "tmdb_anime_universe" to "Anime Universe"
                        "Trending Today" -> "streams_trending_today" to category.name
                        "✨ Recommended For You", "Recommended For You", "Recommended for you" -> "tmdb_recommended_for_you" to "Recommended For You"
                        "Upcoming Matches", "Upcoming Sports", "Daily Agenda" -> "upcoming_matches" to category.name
                        "Continue Watching" -> "continue_watching" to category.name
                        "Favorite Movies" -> "favorite_movies" to category.name
                        "Favorite TV Shows" -> "favorite_tv_shows" to category.name
                        "⚡ Marvel Cinematic Universe", "Marvel Cinematic Universe" -> "mcu" to category.name
                        "⚔️ Star Wars Universe", "Star Wars Universe" -> "star_wars" to category.name
                        "🦇 DC Extended Universe", "DC Extended Universe" -> "dc" to category.name
                        "⚡ WWE Live & Replay", "WWE Live & Replay" -> "wwe_moviebox" to category.name
                        "🎬 Nollywood Movies", "Nollywood Movies" -> "nollywood_movies" to category.name
                        "🌍 Kenyan Movies & Series", "Kenyan Movies & Series", "🌍 Kenyan Series", "Kenyan Series" -> "kenyan_series" to category.name
                        "Kenyan Series & Movies" -> "streams_kenyan_content" to category.name

                        else -> {
                            val name = category.name
                            when {
                                name.startsWith("Popular on") || name.startsWith("Popolari su") -> {
                                    val platform = name.substringAfter("on ").substringAfter("su ").trim()
                                    val providerId = when (platform) {
                                        "Netflix" -> 8
                                        "Disney+" -> 337
                                        "Hulu" -> 15
                                        "HBO" -> 384
                                        "Apple TV+" -> 350
                                        "Amazon" -> 10
                                        else -> 0
                                    }
                                    if (providerId != 0) "tmdb_watch_provider_movies_$providerId" to name else name to name
                                }
                                else -> name to name
                            }
                        }
                    }
                    
                    if (genreId.isNotEmpty()) {
                        findNavController().navigate(
                            HomeTvFragmentDirections.actionHomeToGenre(
                                id = genreId,
                                name = genreName
                            )
                        )
                    }
                }
            }
            setItemSpacing(resources.getDimension(R.dimen.home_spacing).toInt() * 2)
        }

        if (binding.vgvHome.visibility == View.VISIBLE) {
            binding.vgvHome.requestFocus()
        } else {
            binding.root.requestFocus()
        }
    }

    private fun isSingleFeedProvider(): Boolean {
        val provider = UserPreferences.currentProvider ?: return false
        return provider is com.nexastream.app.providers.VipindiProvider ||
            provider is com.nexastream.app.providers.CyWebProvider ||
            provider.name.contains("Vipindi", ignoreCase = true) ||
            provider.name.contains("CyWeb", ignoreCase = true)
    }

    private fun displayHome(loadedCategories: List<Category>) {
        val categories = loadedCategories.filterNot { it.name.contains("short", ignoreCase = true) }
        val tvCategories = if (isSingleFeedProvider()) {
            categories
        } else {
            val featuredCategory = categories.firstOrNull { it.name == Category.FEATURED }
            val bannerCategories = categories.filter {
                it.name == Category.FEATURED ||
                    it.name.equals("Series Banner", ignoreCase = true)
            }
            fun mediaItems(items: List<AppAdapter.Item>) = items.filter { it is Movie || it is TvShow }
            fun mediaKey(item: AppAdapter.Item) = when (item) {
                is Movie -> "movie:${item.id}"
                is TvShow -> "tv:${item.id}"
                else -> item.hashCode().toString()
            }

            val namedFallbackHero = categories.firstOrNull { category ->
                category.name.equals("Recommended For You", ignoreCase = true) ||
                    category.name.equals("✨ Recommended For You", ignoreCase = true) ||
                    category.name.equals("Recommended Vibes", ignoreCase = true) ||
                    category.name.equals("⭐ Recommended Vibes", ignoreCase = true) ||
                    category.name.equals("Trending Today", ignoreCase = true) ||
                    category.name.equals("Trending Series", ignoreCase = true) ||
                    category.name.equals("Popular Movies", ignoreCase = true) ||
                    category.name.equals("Popular TV Shows", ignoreCase = true)
            }
            val genericFallbackHero = categories.firstOrNull { category ->
                !category.name.contains("live", ignoreCase = true) &&
                    !category.name.contains("sport", ignoreCase = true) &&
                    !category.name.contains("upcoming", ignoreCase = true) &&
                    mediaItems(category.list).isNotEmpty()
            }
            val heroItems = (
                mediaItems(bannerCategories.flatMap { it.list }).ifEmpty {
                    mediaItems(namedFallbackHero?.list.orEmpty()).ifEmpty {
                        mediaItems(genericFallbackHero?.list.orEmpty())
                    }
                }
            ).distinctBy(::mediaKey).take(10)
            val heroCategory = heroItems.takeIf { it.isNotEmpty() }?.let { items ->
                Category(Category.FEATURED, items).apply {
                    selectedIndex = featuredCategory?.selectedIndex
                        ?.coerceIn(0, items.lastIndex)
                        ?: 0
                }
            }
            val displayCategories = if (heroCategory != null) {
                categories.filterNot { it in bannerCategories }
            } else {
                categories
            }
            val liveSportsCategory = displayCategories.firstOrNull {
                it.name.equals("Live Sports", ignoreCase = true) ||
                    it.name.equals("Live Sports (CDN)", ignoreCase = true)
            }
            val upcomingCategory = displayCategories.firstOrNull {
                it.name.equals("Upcoming Matches", ignoreCase = true) ||
                    it.name.equals("Upcoming Sports", ignoreCase = true) ||
                    it.name.equals("Upcoming & Recent", ignoreCase = true) ||
                    it.name.equals("Daily Agenda", ignoreCase = true)
            }

            val combinedSportsList = ((liveSportsCategory?.list.orEmpty()) + (upcomingCategory?.list.orEmpty()))
                .distinctBy { item ->
                    when (item) {
                        is SportMatch -> "sportmatch:${item.id}"
                        is TvShow -> "tvshow:${item.id}"
                        is Movie -> "movie:${item.id}"
                        else -> item.hashCode().toString()
                    }
                }
                .sortedWith { a, b ->
                    val aLive = (a as? SportMatch)?.isLiveMatch == true
                    val bLive = (b as? SportMatch)?.isLiveMatch == true
                    when {
                        aLive && !bLive -> -1
                        !aLive && bLive -> 1
                        else -> 0
                    }
                }

            val combinedSportsCategory = if (combinedSportsList.isNotEmpty()) {
                val baseCategory = liveSportsCategory ?: upcomingCategory
                Category("Live Sports", combinedSportsList).apply {
                    itemType = baseCategory?.itemType ?: AppAdapter.Type.CATEGORY_TV_ITEM
                }
            } else null

            val livestreamCategory = displayCategories.firstOrNull {
                it.name.equals("Livestream", ignoreCase = true) ||
                    it.name.startsWith("Livestream", ignoreCase = true) ||
                    it.name.equals("CDN Live Channels", ignoreCase = true) ||
                    it.name.equals("CDN Live TV & Channels", ignoreCase = true) ||
                    it.name.equals("Live Channels", ignoreCase = true) ||
                    it.name.equals("Live Sports & TV", ignoreCase = true)
            }
            val recommendedCategory = displayCategories.firstOrNull {
                it.name.contains("recommended", ignoreCase = true) ||
                    it.name.contains("because you watched", ignoreCase = true)
            }
            val priorityCategories = listOfNotNull(
                heroCategory,
                combinedSportsCategory,
                livestreamCategory,
                recommendedCategory,
            )
            val omittedCategories = setOfNotNull(
                heroCategory,
                liveSportsCategory,
                upcomingCategory,
                livestreamCategory,
                recommendedCategory
            )
            priorityCategories + displayCategories.filterNot { it in omittedCategories }
        }
        tvCategories
            .find { it.name == Category.FEATURED }
            ?.also {
                val index = appAdapter.items
                    .filterIsInstance<Category>()
                    .find { item -> item.name == Category.FEATURED }
                    ?.selectedIndex
                    ?: 0
                it.selectedIndex = index.coerceIn(0, it.list.lastIndex.coerceAtLeast(0))
                resetSwiperSchedule()
            }

        tvCategories
            .find { it.name == Category.CONTINUE_WATCHING }
            ?.also {
                it.name = getString(R.string.home_continue_watching)
                it.list.forEach { show ->
                    when (show) {
                        is Episode -> show.itemType = AppAdapter.Type.EPISODE_CONTINUE_WATCHING_TV_ITEM
                        is Movie -> show.itemType = AppAdapter.Type.MOVIE_CONTINUE_WATCHING_TV_ITEM
                    }
                }
            }

        tvCategories
            .find { it.name == Category.FAVORITE_MOVIES }
            ?.also { it.name = getString(R.string.home_favorite_movies) }

        tvCategories
            .find { it.name == Category.FAVORITE_TV_SHOWS }
            ?.also { it.name = getString(R.string.home_favorite_tv_shows) }

        appAdapter.submitList(
            tvCategories
                .filter { it.list.isNotEmpty() }
                .onEach { category ->
                    if (category.name != getString(R.string.home_continue_watching)) {
                        val isLive = isLiveContentCategory(category.name)
                        category.list.forEach { show ->
                            if (isLive) {
                                when (show) {
                                    is SportMatch -> show.itemType = AppAdapter.Type.SPORT_MATCH_ITEM
                                    is Episode -> show.itemType = AppAdapter.Type.EPISODE_TV_ITEM
                                    is TvShow -> show.itemType = AppAdapter.Type.LIVESTREAM_TV_ITEM
                                    is Movie -> show.itemType = AppAdapter.Type.MOVIE_TV_ITEM
                                }
                            } else {
                                when (show) {
                                    is Episode -> show.itemType = AppAdapter.Type.EPISODE_TV_ITEM
                                    is Movie -> show.itemType = AppAdapter.Type.MOVIE_TV_ITEM
                                    is TvShow -> show.itemType = AppAdapter.Type.TV_SHOW_TV_ITEM
                                    is SportMatch -> show.itemType = AppAdapter.Type.SPORT_MATCH_ITEM
                                }
                            }
                        }
                    }
                    category.itemSpacing = resources.getDimension(R.dimen.home_spacing).toInt()
                    category.itemType = when (category.name) {
                        Category.FEATURED -> AppAdapter.Type.CATEGORY_TV_COMPOSITE_HERO
                        else -> AppAdapter.Type.CATEGORY_TV_ITEM
                    }
                }
        )
    }

    private fun isLiveContentCategory(name: String): Boolean {
        val lower = name.lowercase().trim()
        return lower == "live sports" ||
            lower == "live sports (cdn)" ||
            lower == "live sports & tv" ||
            lower == "livestream" ||
            lower.startsWith("livestream") ||
            lower == "cdn live channels" ||
            lower == "cdn live tv & channels" ||
            lower == "cdn live tv" ||
            lower == "live channels"
    }

    fun resetSwiperSchedule() {
        swiperHandler.removeCallbacksAndMessages(null)
    }
}
