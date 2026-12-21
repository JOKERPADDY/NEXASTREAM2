package com.nexastream.app.fragments.movies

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
import androidx.recyclerview.widget.RecyclerView
import com.nexastream.app.R
import com.nexastream.app.adapters.AppAdapter
import com.nexastream.app.database.AppDatabase
import com.nexastream.app.databinding.FragmentMoviesMobileBinding
import com.nexastream.app.models.Category
import com.nexastream.app.models.Movie
import com.nexastream.app.models.TvShow
import com.nexastream.app.providers.Provider
import com.nexastream.app.ui.SpacingItemDecoration
import com.nexastream.app.utils.UserPreferences
import com.nexastream.app.utils.dp
import com.nexastream.app.utils.CacheUtils
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MoviesMobileFragment : Fragment() {

    private var hasAutoCleared409: Boolean = false

    private var _binding: FragmentMoviesMobileBinding? = null
    private val binding get() = _binding!!

    private val viewModel: MoviesViewModel by viewModels()

    private val appAdapter = AppAdapter()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentMoviesMobileBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        initializeMovies()

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.state.flowWithLifecycle(lifecycle, Lifecycle.State.STARTED).collect { state ->
                when (state) {
                    MoviesViewModel.State.Loading -> binding.isLoading.apply {
                        root.visibility = View.VISIBLE
                        pbIsLoading.visibility = View.VISIBLE
                        gIsLoadingRetry.visibility = View.GONE
                    }
                    MoviesViewModel.State.LoadingMore -> appAdapter.isLoading = true
                    is MoviesViewModel.State.SuccessLoading -> {
                        displayMovies(state.movies, state.categories, state.hasMore)
                        appAdapter.isLoading = false
                        binding.isLoading.root.visibility = View.GONE
                    }
                    is MoviesViewModel.State.FailedLoading -> {
                        val code = (state.error as? retrofit2.HttpException)?.code()
                        if (code == 409 && !hasAutoCleared409) {
                            hasAutoCleared409 = true
                            CacheUtils.clearAppCache(requireContext())
                            android.widget.Toast.makeText(requireContext(), getString(com.nexastream.app.R.string.clear_cache_done_409), android.widget.Toast.LENGTH_SHORT).show()
                            viewModel.getMovies()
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
                                val doRetry = { viewModel.getMovies() }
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


    private fun initializeMovies() {
        binding.rvMovies.apply {
            adapter = appAdapter.apply {
                stateRestorationPolicy = RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY
            }
            addItemDecoration(
                SpacingItemDecoration(10.dp(requireContext()))
            )
        }
    }

    private fun displayMovies(movies: List<Movie>, categories: List<Category>, hasMore: Boolean) {
        val itemSpacing = 8.dp(requireContext())
        if (categories.isNotEmpty()) {
            val mobileItems = categories.map { category ->
                val isHero = category.name == Category.FEATURED || category.name.contains("banner", ignoreCase = true)
                val itemType = if (isHero) AppAdapter.Type.CATEGORY_MOBILE_SWIPER else AppAdapter.Type.CATEGORY_MOBILE_ITEM
                category.copy(
                    list = category.list.map { show ->
                        when (show) {
                            is Movie -> show.copy(banner = show.banner?.takeIf { it.isNotBlank() } ?: show.poster).apply {
                                this.itemType = if (isHero) AppAdapter.Type.MOVIE_SWIPER_MOBILE_ITEM else AppAdapter.Type.MOVIE_GRID_MOBILE_ITEM
                            }
                            is TvShow -> show.copy(banner = show.banner?.takeIf { it.isNotBlank() } ?: show.poster).apply {
                                this.itemType = if (isHero) AppAdapter.Type.TV_SHOW_SWIPER_MOBILE_ITEM else AppAdapter.Type.TV_SHOW_GRID_MOBILE_ITEM
                            }
                            else -> show
                        }
                    }
                ).apply {
                    this.itemType = itemType
                    this.itemSpacing = itemSpacing
                }
            }
            appAdapter.submitList(mobileItems)
        } else {
            val featuredList = movies.take(6).map {
                it.copy(banner = it.banner?.takeIf { it.isNotBlank() } ?: it.poster).apply { this.itemType = AppAdapter.Type.MOVIE_SWIPER_MOBILE_ITEM }
            }
            val featuredCategory = Category(Category.FEATURED, featuredList).apply {
                this.itemType = AppAdapter.Type.CATEGORY_MOBILE_SWIPER
                this.itemSpacing = itemSpacing
            }
            val allCategoryItems = movies.map {
                it.copy().apply { this.itemType = AppAdapter.Type.MOVIE_GRID_MOBILE_ITEM }
            }
            val allCategory = Category("All Movies", allCategoryItems).apply {
                this.itemType = AppAdapter.Type.CATEGORY_MOBILE_ITEM
                this.itemSpacing = itemSpacing
            }
            appAdapter.submitList(listOf(featuredCategory, allCategory))
        }

        if (hasMore) {
            appAdapter.setOnLoadMoreListener { viewModel.loadMoreMovies() }
        } else {
            appAdapter.setOnLoadMoreListener(null)
        }
    }
}
