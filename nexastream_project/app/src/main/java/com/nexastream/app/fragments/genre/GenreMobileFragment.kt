package com.nexastream.app.fragments.genre

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.flowWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.navArgs
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.nexastream.app.adapters.AppAdapter
import com.nexastream.app.database.AppDatabase
import com.nexastream.app.databinding.FragmentGenreMobileBinding
import com.nexastream.app.databinding.HeaderGenreMobileBinding
import com.nexastream.app.models.Category
import com.nexastream.app.models.Genre
import com.nexastream.app.models.Movie
import com.nexastream.app.models.TvShow
import com.nexastream.app.ui.SpacingItemDecoration
import com.nexastream.app.ui.components.SafeGridLayoutManager
import com.nexastream.app.ui.components.SafeLinearLayoutManager
import com.nexastream.app.utils.CacheUtils
import com.nexastream.app.utils.dp
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
open class GenreMobileFragment : Fragment() {

    private var hasAutoCleared409: Boolean = false

    private var _binding: FragmentGenreMobileBinding? = null
    private val binding get() = _binding!!

    private val args by navArgs<GenreMobileFragmentArgs>()
    private val viewModel: GenreViewModel by viewModels()

    private val appAdapter = AppAdapter()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentGenreMobileBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        initializeGenre()

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.state.flowWithLifecycle(lifecycle, Lifecycle.State.STARTED).collect { state ->
                when (state) {
                    GenreViewModel.State.Loading -> binding.isLoading.apply {
                        root.visibility = View.VISIBLE
                        pbIsLoading.visibility = View.VISIBLE
                        gIsLoadingRetry.visibility = View.GONE
                    }
                    GenreViewModel.State.LoadingMore -> appAdapter.isLoading = true
                    is GenreViewModel.State.SuccessLoading -> {
                        displayGenre(state.genre, state.hasMore)
                        appAdapter.isLoading = false
                        binding.isLoading.root.visibility = View.GONE
                    }
                    is GenreViewModel.State.FailedLoading -> {
                        val code = (state.error as? retrofit2.HttpException)?.code()
                        if (code == 409 && !hasAutoCleared409) {
                            hasAutoCleared409 = true
                            CacheUtils.clearAppCache(requireContext())
                            android.widget.Toast.makeText(requireContext(), getString(com.nexastream.app.R.string.clear_cache_done_409), android.widget.Toast.LENGTH_SHORT).show()
                            viewModel.getGenre()
                            return@collect
                        }
                        Toast.makeText(
                            requireContext(),
                            state.error.message ?: "",
                            Toast.LENGTH_SHORT
                        ).show()
                        if (appAdapter.isLoading) {
                            appAdapter.isLoading = false
                        } else {
                            binding.isLoading.apply {
                                pbIsLoading.visibility = View.GONE
                                gIsLoadingRetry.visibility = View.VISIBLE
                                val doRetry = { viewModel.getGenre() }
                                btnIsLoadingRetry.setOnClickListener { doRetry() }
                                btnIsLoadingClearCache.setOnClickListener {
                                    CacheUtils.clearAppCache(requireContext())
                                    android.widget.Toast.makeText(requireContext(), getString(com.nexastream.app.R.string.clear_cache_done), android.widget.Toast.LENGTH_SHORT).show()
                                    doRetry()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }


    private fun initializeGenre() {
        binding.rvGenre.apply {
            if (args.id == "cdn_sports" || args.id == "upcoming_matches" || args.id == "cdn_all_channels" || args.id.startsWith("cdn_")) {
                layoutManager = SafeLinearLayoutManager(context)
                addItemDecoration(
                    SpacingItemDecoration(20.dp(requireContext()), 0)
                )
            } else {
                layoutManager = SafeGridLayoutManager(context, 3).also {
                    it.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                        override fun getSpanSize(position: Int): Int {
                            val viewType = try {
                                appAdapter.getItemViewType(position)
                            } catch (e: Exception) {
                                return 1
                            }
                            return when (AppAdapter.Type.entries.getOrNull(viewType)) {
                                AppAdapter.Type.HEADER -> it.spanCount
                                else -> 1
                            }
                        }
                    }
                }
                addItemDecoration(
                    SpacingItemDecoration(10.dp(requireContext()))
                )
            }
            adapter = appAdapter.apply {
                stateRestorationPolicy = RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY
            }
        }
    }

    private fun isMobileCatalogGenre(): Boolean = args.id.lowercase() in setOf(
        "kids",
        "anime",
        "tmdb_kids_family",
        "tmdb_anime_universe",
        "streams_kids",
        "streams_anime",
    )

    private fun isMobileHeroCategory(category: Category): Boolean =
        category.name.isBlank() ||
            category.name.contains("banner", ignoreCase = true) ||
            category.name.contains("featured", ignoreCase = true) ||
            category.itemType == AppAdapter.Type.CATEGORY_MOBILE_SWIPER ||
            category.itemType == AppAdapter.Type.CATEGORY_TV_COMPOSITE_HERO

    private fun buildMobileCatalogItems(genre: Genre): List<AppAdapter.Item> {
        val itemSpacing = 8.dp(requireContext())
        val mobileItems = genre.shows.map { item ->
            when (item) {
                is Category -> {
                    val isHero = isMobileHeroCategory(item)
                    val itemType = if (isHero) {
                        AppAdapter.Type.CATEGORY_MOBILE_SWIPER
                    } else {
                        AppAdapter.Type.CATEGORY_MOBILE_ITEM
                    }
                    item.copy(
                        list = item.list.map { child ->
                            when (child) {
                                is Movie -> child.copy(banner = child.banner?.takeIf { it.isNotBlank() } ?: child.poster).apply {
                                    this.itemType = if (isHero) AppAdapter.Type.MOVIE_SWIPER_MOBILE_ITEM
                                    else AppAdapter.Type.MOVIE_GRID_MOBILE_ITEM
                                }
                                is TvShow -> child.copy(banner = child.banner?.takeIf { it.isNotBlank() } ?: child.poster).apply {
                                    this.itemType = if (isHero) AppAdapter.Type.TV_SHOW_SWIPER_MOBILE_ITEM
                                    else AppAdapter.Type.TV_SHOW_GRID_MOBILE_ITEM
                                }
                                else -> child
                            }
                        }
                    ).apply {
                        this.itemType = itemType
                        this.itemSpacing = itemSpacing
                        selectedIndex = item.selectedIndex
                    }
                }
                is Movie -> item.copy().apply { itemType = AppAdapter.Type.MOVIE_GRID_MOBILE_ITEM }
                is TvShow -> item.copy().apply { itemType = AppAdapter.Type.TV_SHOW_GRID_MOBILE_ITEM }
                else -> item
            }
        }.toMutableList()

        val categories = mobileItems.filterIsInstance<Category>()
        // The Kids/Anime catalog currently returns sections without a banners array.
        if (categories.isNotEmpty() && categories.none(::isMobileHeroCategory)) {
            val featuredItems = categories.flatMap { it.list }
                .distinctBy { item ->
                    when (item) {
                        is Movie -> "movie:${item.id}"
                        is TvShow -> "series:${item.id}"
                        else -> "${item.javaClass.name}:${item.hashCode()}"
                    }
                }
                .take(4)
                .map { item ->
                    when (item) {
                        is Movie -> item.copy(banner = item.banner?.takeIf { it.isNotBlank() } ?: item.poster).apply { itemType = AppAdapter.Type.MOVIE_SWIPER_MOBILE_ITEM }
                        is TvShow -> item.copy(banner = item.banner?.takeIf { it.isNotBlank() } ?: item.poster).apply { itemType = AppAdapter.Type.TV_SHOW_SWIPER_MOBILE_ITEM }
                        else -> item
                    }
                }
            if (featuredItems.isNotEmpty()) {
                mobileItems.add(
                    0,
                    Category(Category.FEATURED, featuredItems).apply {
                        itemType = AppAdapter.Type.CATEGORY_MOBILE_SWIPER
                        this.itemSpacing = itemSpacing
                    }
                )
            }
        }

        return mobileItems
    }

    private fun displayGenre(genre: Genre, hasMore: Boolean) {
        appAdapter.setHeader(
            binding = { parent ->
                HeaderGenreMobileBinding.inflate(
                    LayoutInflater.from(parent.context),
                    parent,
                    false
                )
            },
            bind = { binding ->
                binding.tvGenreName.text = genre.name.takeIf { it.isNotEmpty() } ?: args.name
            }
        )

        val isMobileCatalog = isMobileCatalogGenre()
        val items = if (isMobileCatalog) buildMobileCatalogItems(genre) else genre.shows.onEach {
            when (it) {
                is Movie -> it.itemType = AppAdapter.Type.MOVIE_GRID_MOBILE_ITEM
                is TvShow -> it.itemType = AppAdapter.Type.TV_SHOW_GRID_MOBILE_ITEM
                is Category -> {
                    it.itemType = AppAdapter.Type.CATEGORY_MOBILE_ITEM
                    it.itemSpacing = 8.dp(requireContext())
                }
            }
        }
        appAdapter.submitList(items)

        if (hasMore && !isMobileCatalog) {
            appAdapter.setOnLoadMoreListener { viewModel.loadMore() }
        } else {
            appAdapter.setOnLoadMoreListener(null)
        }
    }
}
