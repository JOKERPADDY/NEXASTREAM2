package com.nexastream.app.fragments.providers

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexastream.app.models.Provider as ModelProvider
import com.nexastream.app.providers.Provider
import com.nexastream.app.providers.TmdbProvider
import com.nexastream.app.providers.NexaHomeProvider
import com.nexastream.app.providers.StreamsProvider
import com.nexastream.app.utils.ParentalControlUtils
import com.nexastream.app.utils.UserPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class ProvidersViewModel @Inject constructor() : ViewModel() {

    private val _state = MutableStateFlow<State>(State.Loading)
    val state: Flow<State> = _state

    sealed class State {
        data object Loading : State()
        data class SuccessLoading(val providers: List<ModelProvider>) : State()
        data class FailedLoading(val error: Exception) : State()
    }

    init {
        getProviders(UserPreferences.providerLanguage)
    }

    fun getProviders(language: String? = null) = viewModelScope.launch(Dispatchers.IO) {
        _state.emit(State.Loading)

        try {
            val isFavoritesFilter = language == "favorites"
            val favorites = UserPreferences.favoriteProviders
            val isFamilyActive = ParentalControlUtils.isParentalControlOrFamilyActive()

            val providers = Provider.providers.keys
                .filter { provider ->
                    if (isFamilyActive && ParentalControlUtils.isMatureProvider(provider)) return@filter false
                    if (provider is NexaHomeProvider) return@filter true
                    if (isFavoritesFilter) {
                        favorites.contains(provider.name)
                    } else {
                        language == null || provider.language == language 
                    }
                }
                .sortedBy { it.name }
                .toMutableList()

            if (language == null || isFavoritesFilter) {
                val availableLanguages = Provider.providers.keys.map { it.language }.distinct()
                availableLanguages.forEach { lang ->
                    if (lang != "pl") {
                        val tmdbName = "TMDb (${getLanguageDisplayName(lang)})"
                        if (!isFavoritesFilter || favorites.contains(tmdbName)) {
                            providers.add(TmdbProvider(lang))
                        }
                    }
                }
            } else {
                if (language != "pl") {
                    providers.add(TmdbProvider(language))
                }
            }

            val modelProviders = providers.map {
                val name = if (it is TmdbProvider) {
                    "TMDb (${getLanguageDisplayName(it.language)})"
                } else {
                    it.name
                }
                ModelProvider(
                    name = name,
                    logo = it.logo,
                    language = it.language,
                    provider = it,
                    isFavorite = favorites.contains(name)
                )
            }.sortedWith(
                compareBy<ModelProvider> { it.provider !is StreamsProvider && it.provider !is NexaHomeProvider }
                    .thenBy { it.provider !is StreamsProvider }
                    .thenBy { it.provider is TmdbProvider }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
            )

            val filteredModelProviders = ParentalControlUtils.filterItems(modelProviders)

            _state.emit(State.SuccessLoading(filteredModelProviders))
        } catch (e: Exception) {
            Log.e("ProvidersViewModel", "getProviders: ", e)
            _state.emit(State.FailedLoading(e))
        }
    }

    private fun getLanguageDisplayName(languageCode: String): String {
        return Locale.forLanguageTag(languageCode).displayLanguage
    }
}
