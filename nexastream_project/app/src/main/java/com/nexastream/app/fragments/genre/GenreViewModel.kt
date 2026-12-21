package com.nexastream.app.fragments.genre

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexastream.app.adapters.AppAdapter
import com.nexastream.app.database.AppDatabase
import com.nexastream.app.models.Genre
import com.nexastream.app.models.Movie
import com.nexastream.app.models.TvShow
import com.nexastream.app.utils.ParentalControlUtils
import com.nexastream.app.utils.UserPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class GenreViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val database: AppDatabase
) : ViewModel() {

    private var id: String = savedStateHandle.get<String>("id") ?: ""
    private val _state = MutableStateFlow<State>(State.Loading)

    fun loadGenreForId(newId: String) {
        if (id == newId) return
        id = newId
        page = 1
        getGenre()
    }
    
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: Flow<State> = _state.flatMapLatest { state ->
        if (state is State.SuccessLoading) {
            val shows = state.genre.shows
            if (shows.isEmpty()) {
                flowOf(state)
            } else {
                val movies = shows.filterIsInstance<Movie>()
                val tvShows = shows.filterIsInstance<TvShow>()
                
                val moviesDbFlow = if (movies.isEmpty()) flowOf(emptyList<Movie>()) else database.movieDao().getByIds(movies.map { it.id })
                val tvShowsDbFlow = if (tvShows.isEmpty()) flowOf(emptyList<TvShow>()) else database.tvShowDao().getByIds(tvShows.map { it.id })
                
                combine(moviesDbFlow, tvShowsDbFlow) { mDb, tvDb ->
                    val mDbMap = mDb.associateBy { it.id }
                    val tvDbMap = tvDb.associateBy { it.id }
                    
                    val mergedShows = shows.map { item ->
                        when (item) {
                            is Movie -> mDbMap[item.id]?.takeIf { !item.isSame(it) }?.let { item.copy().merge(it) } ?: item
                            is TvShow -> tvDbMap[item.id]?.takeIf { !item.isSame(it) }?.let { item.copy().merge(it) } ?: item
                            else -> item
                        }
                    }
                    // Keep category rows (used by the TV Kids and Anime layouts) in the genre state.
                    val filteredMerged = ParentalControlUtils.filterItems(mergedShows)
                    State.SuccessLoading(
                        genre = state.genre.copy(shows = filteredMerged),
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
        object Loading : State()
        object LoadingMore : State()
        data class SuccessLoading(val genre: Genre, val hasMore: Boolean) : State()
        data class FailedLoading(val error: Exception) : State()
    }

    init {
        getGenre()
    }

    fun getGenre() = viewModelScope.launch(Dispatchers.IO) {
        _state.emit(State.Loading)

        try {
            val genre = runCatching {
                getGenreFromProvider(id, 1)
            }.getOrElse {
                com.nexastream.app.providers.NexaHomeProvider.getGenre(id, 1)
            }.let { g ->
                if (g.shows.isEmpty() && (id == "kids" || id == "anime" || id == "explore" || id == "all_content")) {
                    com.nexastream.app.providers.NexaHomeProvider.getGenre(id, 1)
                } else {
                    g
                }
            }

            page = 1
            val filteredShows = ParentalControlUtils.filterItems(genre.shows)
            val filteredGenre = genre.copy(shows = filteredShows)

            _state.emit(State.SuccessLoading(filteredGenre, filteredShows.isNotEmpty()))
        } catch (e: Exception) {
            Log.e("GenreViewModel", "getGenre: ", e)
            runCatching {
                val rawFallback = com.nexastream.app.providers.NexaHomeProvider.getGenre(id, 1)
                val filteredShows = ParentalControlUtils.filterItems(rawFallback.shows)
                val fallbackGenre = rawFallback.copy(shows = filteredShows)
                _state.emit(State.SuccessLoading(fallbackGenre, filteredShows.isNotEmpty()))
            }.getOrElse {
                _state.emit(State.FailedLoading(e))
            }
        }
    }

    fun loadMore() = viewModelScope.launch(Dispatchers.IO) {
        val currentState = _state.value
        if (currentState is State.SuccessLoading) {
            _state.emit(State.LoadingMore)

            try {
                val genre = runCatching {
                    getGenreFromProvider(id, page + 1)
                }.getOrElse {
                    com.nexastream.app.providers.NexaHomeProvider.getGenre(id, page + 1)
                }

                page += 1
                val filteredNewShows = ParentalControlUtils.filterItems(genre.shows)
                val combinedShows = currentState.genre.shows + filteredNewShows

                _state.emit(
                    State.SuccessLoading(
                        genre = currentState.genre.copy(shows = combinedShows),
                        hasMore = filteredNewShows.isNotEmpty(),
                    )
                )
            } catch (e: Exception) {
                Log.e("GenreViewModel", "loadMore: ", e)
                _state.emit(State.FailedLoading(e))
            }
        }
    }

    private suspend fun getGenreFromProvider(id: String, page: Int): Genre {
        return UserPreferences.currentProvider.getGenre(id, page)
    }
}
