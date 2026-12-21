package com.nexastream.app.fragments.search

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.KeyEvent
import android.view.animation.AlphaAnimation
import android.view.animation.Animation
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.flowWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.leanback.widget.OnChildViewHolderSelectedListener
import androidx.recyclerview.widget.RecyclerView
import com.nexastream.app.R
import com.nexastream.app.adapters.AppAdapter
import com.nexastream.app.databinding.FragmentSearchTvBinding
import com.nexastream.app.models.Category
import com.nexastream.app.models.Episode
import com.nexastream.app.models.Genre
import com.nexastream.app.models.Movie
import com.nexastream.app.models.People
import com.nexastream.app.models.SportMatch
import com.nexastream.app.models.TvShow
import com.nexastream.app.utils.CacheUtils
import com.nexastream.app.utils.LoggingUtils
import com.nexastream.app.utils.setupFocusUpToTopNav
import com.nexastream.app.utils.UserPreferences
import com.nexastream.app.utils.VoiceRecognitionHelper
import com.nexastream.app.utils.hideKeyboard
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import androidx.navigation.fragment.findNavController
import com.nexastream.app.providers.IptvProvider

@AndroidEntryPoint
class SearchTvFragment : Fragment() {

    private var hasAutoCleared409: Boolean = false
    private var _binding: FragmentSearchTvBinding? = null
    private val binding get() = _binding!!

    private val viewModel: SearchViewModel by viewModels()
    private var isGlobalSearchChecked: Boolean = false
    private var currentGridColumns: Int = 1

    private val appAdapter by lazy {
        AppAdapter().apply {
            onMovieClickListener = { movie ->
                val pName = movie.providerName
                if (!pName.isNullOrEmpty() && pName != UserPreferences.currentProvider.name) {
                    val prev = UserPreferences.currentProvider
                    UserPreferences.getProviderByName(pName)?.let {
                        UserPreferences.currentProvider = it
                        if (UserPreferences.previousProviderToRestore == null) {
                            UserPreferences.previousProviderToRestore = prev
                        }
                        Toast.makeText(requireContext(), getString(R.string.switching_to_provider, pName), Toast.LENGTH_SHORT).show()
                    }
                }
                if (movie.id.isNotEmpty()) {
                    runCatching {
                        findNavController().navigate(
                            SearchTvFragmentDirections.actionSearchToMovie(id = movie.id)
                        )
                    }
                }
            }
            onTvShowClickListener = { tvShow ->
                val pName = tvShow.providerName
                if (!pName.isNullOrEmpty() && pName != UserPreferences.currentProvider.name) {
                    val prev = UserPreferences.currentProvider
                    UserPreferences.getProviderByName(pName)?.let {
                        UserPreferences.currentProvider = it
                        if (UserPreferences.previousProviderToRestore == null) {
                            UserPreferences.previousProviderToRestore = prev
                        }
                        Toast.makeText(requireContext(), getString(R.string.switching_to_provider, pName), Toast.LENGTH_SHORT).show()
                    }
                }
                if (tvShow.id.isNotEmpty()) {
                    runCatching {
                        findNavController().navigate(
                            SearchTvFragmentDirections.actionSearchToTvShow(
                                id = tvShow.id,
                                poster = tvShow.poster,
                                banner = tvShow.banner,
                            )
                        )
                    }
                }
            }
        }
    }

    private val voiceHelper by lazy {
        VoiceRecognitionHelper(
            fragment = this,
            onResult = { query ->
                binding.btnSearchVoice.clearAnimation()
                binding.etSearch.setText(query)
                viewModel.search(query)
            },
            onError = { msg ->
                Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
                binding.btnSearchVoice.clearAnimation()
                val isIptv = UserPreferences.currentProvider is IptvProvider
                val hintStringRes = if (isIptv) R.string.search_input_hint_iptv else R.string.search_input_hint
                binding.etSearch.hint = getString(hintStringRes)
            },
            onListeningStateChanged = { _ ->
                binding.btnSearchVoice.startAnimation(AlphaAnimation(1f, 0.3f).apply {
                    duration = 500
                    repeatCount = Animation.INFINITE
                    repeatMode = Animation.REVERSE
                })
                binding.etSearch.hint = getString(R.string.voice_prompt)
            }
        )
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSearchTvBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        initializeSearch()

        viewLifecycleOwner.lifecycleScope.launch {
            kotlinx.coroutines.flow.combine(
                viewModel.searchHistory.flowWithLifecycle(lifecycle, Lifecycle.State.STARTED),
                viewModel.trending.flowWithLifecycle(lifecycle, Lifecycle.State.STARTED),
                viewModel.topRated.flowWithLifecycle(lifecycle, Lifecycle.State.STARTED),
                viewModel.airingToday.flowWithLifecycle(lifecycle, Lifecycle.State.STARTED)
            ) { historyList, trendingList, topRatedList, airingTodayList ->
                if (viewModel.query.isEmpty()) {
                    val categories = mutableListOf<Category>()
                    if (historyList.isNotEmpty()) {
                        val recentItems = historyList.map { searchHist ->
                            if (!searchHist.poster.isNullOrEmpty()) {
                                if (searchHist.mediaType == "tv") {
                                    TvShow(
                                        id = searchHist.mediaId ?: searchHist.query,
                                        title = searchHist.query,
                                        poster = searchHist.poster
                                    ).apply { itemType = AppAdapter.Type.TV_SHOW_TV_ITEM }
                                } else {
                                    Movie(
                                        id = searchHist.mediaId ?: searchHist.query,
                                        title = searchHist.query,
                                        poster = searchHist.poster
                                    ).apply { itemType = AppAdapter.Type.MOVIE_TV_ITEM }
                                }
                            } else {
                                Genre(searchHist.query, searchHist.query).apply {
                                    itemType = AppAdapter.Type.GENRE_GRID_TV_ITEM
                                }
                            }
                        }
                        categories.add(Category(getString(R.string.search_recent), recentItems)
                            .apply { itemType = AppAdapter.Type.CATEGORY_TV_ITEM })
                    }
                    if (trendingList.isNotEmpty()) {
                        categories.add(Category("Trending Now", trendingList.onEach {
                            when (it) {
                                is Movie -> it.itemType = AppAdapter.Type.MOVIE_TV_ITEM
                                is TvShow -> it.itemType = AppAdapter.Type.TV_SHOW_TV_ITEM
                                else -> {
                                    it.itemType = when (it) {
                                        is Episode -> AppAdapter.Type.EPISODE_TV_ITEM
                                        is SportMatch -> AppAdapter.Type.SPORT_MATCH_ITEM
                                        else -> AppAdapter.Type.MOVIE_TV_ITEM
                                    }
                                }
                            }
                        }).apply { itemType = AppAdapter.Type.CATEGORY_TV_ITEM })
                    }
                    if (topRatedList.isNotEmpty()) {
                        categories.add(Category("Top Rated", topRatedList.onEach {
                            when (it) {
                                is Movie -> it.itemType = AppAdapter.Type.MOVIE_TV_ITEM
                                is TvShow -> it.itemType = AppAdapter.Type.TV_SHOW_TV_ITEM
                                else -> {
                                    it.itemType = when (it) {
                                        is Episode -> AppAdapter.Type.EPISODE_TV_ITEM
                                        is SportMatch -> AppAdapter.Type.SPORT_MATCH_ITEM
                                        else -> AppAdapter.Type.MOVIE_TV_ITEM
                                    }
                                }
                            }
                        }).apply { itemType = AppAdapter.Type.CATEGORY_TV_ITEM })
                    }
                    if (airingTodayList.isNotEmpty()) {
                        categories.add(Category("Airing Today", airingTodayList.onEach {
                            when (it) {
                                is Movie -> it.itemType = AppAdapter.Type.MOVIE_TV_ITEM
                                is TvShow -> it.itemType = AppAdapter.Type.TV_SHOW_TV_ITEM
                                else -> {
                                    it.itemType = when (it) {
                                        is Episode -> AppAdapter.Type.EPISODE_TV_ITEM
                                        is SportMatch -> AppAdapter.Type.SPORT_MATCH_ITEM
                                        else -> AppAdapter.Type.TV_SHOW_TV_ITEM
                                    }
                                }
                            }
                        }).apply { itemType = AppAdapter.Type.CATEGORY_TV_ITEM })
                    }
                    categories
                } else emptyList()
            }.collect { categories ->
                if (viewModel.query.isEmpty() && categories.isNotEmpty()) {
                    updateGridColumns(1)
                    appAdapter.submitList(categories)
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.state.flowWithLifecycle(lifecycle, Lifecycle.State.STARTED).collect { state ->
                when (state) {
                    is SearchState.Searching, is SearchState.GlobalSearching -> {
                        binding.isLoading.apply {
                            root.visibility = View.VISIBLE
                            pbIsLoading.visibility = View.VISIBLE
                            gIsLoadingRetry.visibility = View.GONE
                        }
                        appAdapter.isLoading = false
                        appAdapter.setOnLoadMoreListener(null)
                    }
                    is SearchState.SearchingMore -> appAdapter.isLoading = true
                    is SearchState.SuccessSearching -> {
                        displaySearch(state.results, state.hasMore)
                        appAdapter.isLoading = false
                        binding.vgvSearch.visibility = View.VISIBLE
                        binding.isLoading.root.visibility = View.GONE
                    }
                    is SearchState.SuccessGlobalSearching -> {
                        displayGlobalSearch(state.providerResults)
                        appAdapter.isLoading = false
                        binding.vgvSearch.visibility = View.VISIBLE
                        binding.isLoading.root.visibility = View.GONE
                    }
                    is SearchState.FailedSearching -> {
                        val code = (state.error as? retrofit2.HttpException)?.code()
                        if (code == 409 && !hasAutoCleared409) {
                            hasAutoCleared409 = true
                            CacheUtils.clearAppCache(requireContext())
                            Toast.makeText(requireContext(), getString(R.string.clear_cache_done_409), Toast.LENGTH_SHORT).show()
                            if (appAdapter.isLoading) appAdapter.isLoading = false
                            viewModel.search(viewModel.query)
                            return@collect
                        }
                        val errorMsg = state.error.localizedMessage ?: state.error.message ?: getString(R.string.search_error)
                        Toast.makeText(requireContext(), errorMsg, Toast.LENGTH_SHORT).show()
                        if (appAdapter.isLoading) {
                            appAdapter.isLoading = false
                        } else {
                            binding.isLoading.apply {
                                pbIsLoading.visibility = View.GONE
                                gIsLoadingRetry.visibility = View.VISIBLE
                                btnIsLoadingRetry.setOnClickListener { viewModel.searchImmediate(viewModel.query) }
                                btnIsLoadingClearCache.setOnClickListener {
                                    CacheUtils.clearAppCache(requireContext())
                                    Toast.makeText(requireContext(), getString(R.string.clear_cache_done), Toast.LENGTH_SHORT).show()
                                    viewModel.searchImmediate(viewModel.query)
                                }
                                btnIsLoadingErrorDetails.setOnClickListener {
                                    LoggingUtils.showErrorDialog(requireContext(), state.error)
                                }
                                binding.vgvSearch.visibility = View.INVISIBLE
                                binding.etSearch.nextFocusDownId = binding.isLoading.btnIsLoadingRetry.id
                                binding.isLoading.btnIsLoadingRetry.nextFocusUpId = binding.etSearch.id
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        UserPreferences.previousProviderToRestore?.let { prev ->
            UserPreferences.currentProvider = prev
            UserPreferences.previousProviderToRestore = null
        }
        voiceHelper.stopRecognition()
        _binding = null
    }

    private fun submitSearch(): Boolean {
        val query = binding.etSearch.text?.toString().orEmpty()
        hideKeyboard()

        if (isGlobalSearchChecked) {
            if (query.isBlank()) {
                Toast.makeText(requireContext(), getString(R.string.search_empty_query), Toast.LENGTH_SHORT).show()
                return true
            }
            val currentLanguage = UserPreferences.currentProvider?.language ?: "es"
            viewModel.searchGlobal(query, currentLanguage)
        } else {
            viewModel.searchImmediate(query)
        }
        return true
    }

    private fun initializeSearch() {
        val isIptv = UserPreferences.currentProvider is IptvProvider
        val hintStringRes = if (isIptv) R.string.search_input_hint_iptv else R.string.search_input_hint
        binding.etSearch.hint = getString(hintStringRes)

        binding.llGlobalSearch.nextFocusUpId = binding.etSearch.id
        binding.vgvSearch.nextFocusUpId = binding.llGlobalSearch.id

        binding.llGlobalSearch.setOnClickListener {
            isGlobalSearchChecked = !isGlobalSearchChecked
            binding.ivGlobalSearchSwitch.setImageResource(
                if (isGlobalSearchChecked) R.drawable.ic_switch_on else R.drawable.ic_switch_off
            )
        }

        binding.etSearch.apply {
            setOnEditorActionListener { _, actionId, event ->
                val isSubmitAction =
                    actionId == EditorInfo.IME_ACTION_SEARCH ||
                        actionId == EditorInfo.IME_ACTION_DONE ||
                        actionId == EditorInfo.IME_NULL
                val isSubmitKey =
                    event?.action == KeyEvent.ACTION_DOWN &&
                        (event.keyCode == KeyEvent.KEYCODE_ENTER ||
                            event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)

                if (isSubmitAction || isSubmitKey) {
                    return@setOnEditorActionListener submitSearch()
                }
                return@setOnEditorActionListener false
            }

            setOnKeyListener { _, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) {
                    return@setOnKeyListener false
                }

                if (keyCode == KeyEvent.KEYCODE_BACK) {
                    return@setOnKeyListener focusSearchContent()
                }

                if (
                    keyCode == KeyEvent.KEYCODE_ENTER ||
                    keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
                    keyCode == KeyEvent.KEYCODE_SEARCH
                ) {
                    return@setOnKeyListener submitSearch()
                }

                false
            }

            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    if (s.isNullOrBlank()) {
                        val isIptv = UserPreferences.currentProvider is IptvProvider
                        val hintStringRes = if (isIptv) R.string.search_input_hint_iptv else R.string.search_input_hint
                        binding.etSearch.hint = getString(hintStringRes)
                    }
                }
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (!isGlobalSearchChecked) {
                        viewModel.onQueryChanged(s?.toString().orEmpty())
                    }
                }
            })
        }

        binding.btnSearchVoice.apply {
            requestFocus()
            visibility = if (voiceHelper.isAvailable()) View.VISIBLE else View.GONE
            setOnClickListener { if (!voiceHelper.isListening) voiceHelper.startWithPermissionCheck() }
        }

        listOf(binding.btnSearchClear, binding.btnSearchVoice, binding.llGlobalSearch).forEach { view ->
            view.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_BACK) {
                    focusSearchContent()
                } else {
                    false
                }
            }
        }

        binding.btnSearchClear.setOnClickListener {
            binding.etSearch.setText("")
            val isIptv = UserPreferences.currentProvider is IptvProvider
            val hintStringRes = if (isIptv) R.string.search_input_hint_iptv else R.string.search_input_hint
            binding.etSearch.hint = getString(hintStringRes)
            viewModel.search("")
        }

        binding.vgvSearch.apply {
            setupFocusUpToTopNav(activity)
            adapter = appAdapter.apply {
                stateRestorationPolicy = RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY
            }
            setItemSpacing(resources.getDimension(R.dimen.search_spacing).toInt())
            addOnChildViewHolderSelectedListener(object : OnChildViewHolderSelectedListener() {
                override fun onChildViewHolderSelected(
                    parent: RecyclerView,
                    child: RecyclerView.ViewHolder?,
                    position: Int,
                    subposition: Int,
                ) {
                    child?.itemView?.nextFocusUpId =
                        if (position in 0 until currentGridColumns) binding.llGlobalSearch.id
                        else View.NO_ID
                }
            })
        }

        if (binding.etSearch.visibility == View.VISIBLE) {
            binding.etSearch.requestFocus()
        } else {
            binding.root.requestFocus()
        }
    }

    private fun focusSearchContent(): Boolean {
        val hasResults = appAdapter.itemCount > 0 && binding.vgvSearch.visibility == View.VISIBLE
        return when {
            hasResults -> {
                binding.vgvSearch.requestFocus()
            }
            binding.llGlobalSearch.visibility == View.VISIBLE -> {
                binding.llGlobalSearch.requestFocus()
            }
            else -> false
        }
    }

    private fun updateGridColumns(newColumns: Int) {
        if (currentGridColumns != newColumns) {
            currentGridColumns = newColumns
            binding.vgvSearch.post {
                _binding?.vgvSearch?.let { grid ->
                    runCatching {
                        grid.setSelectedPosition(0)
                        grid.setNumColumns(newColumns)
                    }
                }
            }
        }
    }

    private fun displaySearch(list: List<AppAdapter.Item>, hasMore: Boolean) {
        val targetColumns = if (viewModel.query == "") 1 else 6
        updateGridColumns(targetColumns)

        appAdapter.submitList(list.onEach {
            when (it) {
                is Genre -> it.itemType = AppAdapter.Type.GENRE_GRID_TV_ITEM
                is Movie -> it.itemType = AppAdapter.Type.MOVIE_GRID_TV_ITEM
                is TvShow -> it.itemType = AppAdapter.Type.TV_SHOW_GRID_TV_ITEM
                is People -> it.itemType = AppAdapter.Type.PEOPLE_TV_ITEM
                else -> {
                    it.itemType = when (it) {
                        is Episode -> AppAdapter.Type.EPISODE_TV_GRID_ITEM
                        is SportMatch -> AppAdapter.Type.SPORT_MATCH_ITEM
                        else -> AppAdapter.Type.MOVIE_GRID_TV_ITEM
                    }
                }
            }
        })

        if (hasMore && viewModel.query != "") {
            appAdapter.setOnLoadMoreListener { viewModel.loadMore() }
        } else {
            appAdapter.setOnLoadMoreListener(null)
        }
    }

    private fun displayGlobalSearch(providerResults: List<SearchProviderResult>) {
        val categories = providerResults.map { providerResult ->
            val headerTitle = when (val state = providerResult.state) {
                is SearchProviderResult.State.Loading -> "${providerResult.provider.name} - ${getString(R.string.searching)}"
                is SearchProviderResult.State.Error -> "${providerResult.provider.name} - ${getString(R.string.search_error)}"
                is SearchProviderResult.State.Success -> {
                    val count = state.results.size
                    val resultText = if (count == 1) getString(R.string.result) else getString(R.string.results)
                    "${providerResult.provider.name} - $count $resultText"
                }
            }

            val items = (providerResult.state as? SearchProviderResult.State.Success)?.results?.onEach {
                when (it) {
                    is Movie -> it.itemType = AppAdapter.Type.MOVIE_TV_ITEM
                    is TvShow -> it.itemType = AppAdapter.Type.TV_SHOW_TV_ITEM
                    else -> {
                        it.itemType = when (it) {
                            is Episode -> AppAdapter.Type.EPISODE_TV_ITEM
                            is SportMatch -> AppAdapter.Type.SPORT_MATCH_ITEM
                            else -> AppAdapter.Type.MOVIE_TV_ITEM
                        }
                    }
                }
            } ?: emptyList()

            Category(name = headerTitle, list = items).apply {
                itemType = AppAdapter.Type.CATEGORY_TV_ITEM
            }
        }

        updateGridColumns(1)
        appAdapter.submitList(categories)
        appAdapter.setOnLoadMoreListener(null)
    }
}
