package com.nexastream.app.fragments.tv_shows

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexastream.app.database.AppDatabase
import com.nexastream.app.models.TvShow
import com.nexastream.app.providers.StreamsProvider
import com.nexastream.app.utils.ParentalControlUtils
import com.nexastream.app.utils.UserPreferences
import com.nexastream.app.utils.ProviderChangeNotifier
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class TvShowsViewModel @Inject constructor(
    private val database: AppDatabase
) : ViewModel() {

    private val _state = MutableStateFlow<State>(State.Loading)
    
    init {
        viewModelScope.launch {
            ProviderChangeNotifier.providerChangeFlow.collect {
                getTvShows()
            }
        }
    }
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: Flow<State> = _state.flatMapLatest { state ->
        if (state is State.SuccessLoading) {
            if (state.tvShows.isEmpty()) {
                flowOf(state)
            } else {
                database.tvShowDao().getByIds(state.tvShows.map { it.id }).map { tvShowsDb ->
                    val tvShowsById = tvShowsDb.associateBy { it.id }
                    State.SuccessLoading(
                        tvShows = state.tvShows.map { tvShow ->
                            tvShowsById[tvShow.id]?.takeIf { !tvShow.isSame(it) }?.let { tvShow.copy().merge(it) } ?: tvShow
                        },
                        hasMore = state.hasMore
                    )
                }
            }
        } else {
            flowOf(state)
        }
    }.flowOn(Dispatchers.IO)

    private var page = 1

    sealed class State {
        data object Loading : State()
        data object LoadingMore : State()
        data class SuccessLoading(
            val tvShows: List<TvShow> = emptyList(),
            val categories: List<com.nexastream.app.models.Category> = emptyList(),
            val hasMore: Boolean = false
        ) : State()
        data class FailedLoading(val error: Exception) : State()
    }

    init {
        getTvShows()
    }


    fun getTvShows() = viewModelScope.launch(Dispatchers.IO) {
        _state.emit(State.Loading)

        try {
            val provider = UserPreferences.currentProvider
            val genre = runCatching { provider.getGenre("tv_shows", 1) }.getOrNull()
            val rawCategories = genre?.shows?.filterIsInstance<com.nexastream.app.models.Category>().orEmpty()
            val categories = ParentalControlUtils.filterCategories(rawCategories)

            if (categories.isNotEmpty()) {
                _state.emit(State.SuccessLoading(categories = categories, hasMore = false))
            } else {
                val tvShows = ParentalControlUtils.filterItems(provider.getTvShows()).filterIsInstance<TvShow>()
                page = 1
                _state.emit(State.SuccessLoading(tvShows = tvShows, hasMore = tvShows.isNotEmpty()))
            }
        } catch (e: Exception) {
            Log.e("TvShowsViewModel", "getTvShows: ", e)
            _state.emit(State.FailedLoading(e))
        }
    }

    fun loadMoreTvShows() = viewModelScope.launch(Dispatchers.IO) {
        val currentState = _state.value
        if (currentState is State.SuccessLoading) {
            _state.emit(State.LoadingMore)

            try {
                val tvShows = ParentalControlUtils.filterItems(
                    UserPreferences.currentProvider.getTvShows(page + 1)
                ).filterIsInstance<TvShow>()

                page += 1

                _state.emit(
                    State.SuccessLoading(
                        tvShows = currentState.tvShows + tvShows,
                        hasMore = tvShows.isNotEmpty(),
                    )
                )
            } catch (e: Exception) {
                Log.e("TvShowsViewModel", "loadMoreTvShows: ", e)
                _state.emit(State.FailedLoading(e))
            }
        }
    }
}
