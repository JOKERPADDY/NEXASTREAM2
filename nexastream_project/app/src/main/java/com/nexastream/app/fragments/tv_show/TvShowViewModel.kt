package com.nexastream.app.fragments.tv_show

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexastream.app.database.AppDatabase
import com.nexastream.app.models.TvShow
import com.nexastream.app.utils.ParentalControlUtils
import com.nexastream.app.utils.UserPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class TvShowViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val database: AppDatabase
) : ViewModel() {

    private val id: String = savedStateHandle.get<String>("id") ?: ""
    private val _state = MutableStateFlow<State>(State.Loading)
    val state: Flow<State> = combine(
        _state,
        database.tvShowDao().getByIdAsFlow(id)
    ) { state, tvShowDb ->
        if (state is State.SuccessLoading) {
            State.SuccessLoading(
                tvShow = state.tvShow.copy().apply {
                    tvShowDb?.let { merge(it) }
                }
            )
        } else state
    }.flowOn(Dispatchers.IO)

    sealed class State {
        data object Loading : State()
        data class SuccessLoading(val tvShow: TvShow) : State()
        data class FailedLoading(val error: Exception) : State()
    }

    init {
        getTvShow()
    }


    fun getTvShow() = viewModelScope.launch(Dispatchers.IO) {
        _state.emit(State.Loading)

        try {
            var tvShow = runCatching { UserPreferences.currentProvider.getTvShow(id) }.getOrNull()
            if (tvShow == null || (tvShow.seasons.isEmpty() && !id.all { it.isDigit() })) {
                val fallbackProviders = listOf(
                    com.nexastream.app.providers.MovieBoxProvider,
                    com.nexastream.app.providers.GengaProvider,
                    com.nexastream.app.providers.NexaHomeProvider,
                    com.nexastream.app.providers.SflixProvider
                )
                for (provider in fallbackProviders) {
                    if (provider == UserPreferences.currentProvider) continue
                    val res = runCatching {
                        kotlinx.coroutines.withTimeoutOrNull(2_500) { provider.getTvShow(id) }
                    }.getOrNull()
                    if (res != null && (res.seasons.isNotEmpty() || res.title.isNotBlank())) {
                        tvShow = res
                        break
                    }
                }
            }
            var finalTvShow = tvShow ?: UserPreferences.currentProvider.getTvShow(id)

            if (ParentalControlUtils.isParentalControlOrFamilyActive()) {
                val filteredRecs = ParentalControlUtils.filterShows(finalTvShow.recommendations)
                finalTvShow = finalTvShow.copy(recommendations = filteredRecs)
            }

            _state.emit(State.SuccessLoading(finalTvShow))
        } catch (e: Exception) {
            Log.e("TvShowViewModel", "getTvShow: ", e)
            _state.emit(State.FailedLoading(e))
        }
    }
}
