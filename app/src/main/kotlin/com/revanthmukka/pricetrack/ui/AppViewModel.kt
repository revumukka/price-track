package com.revanthmukka.pricetrack.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.revanthmukka.pricetrack.data.settings.AppSettings
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AppUiState(
  val loading: Boolean = true,
  val settings: AppSettings = AppSettings(),
)

@HiltViewModel
class AppViewModel
  @Inject
  constructor(
    private val settings: SettingsRepository,
  ) : ViewModel() {
    val state: StateFlow<AppUiState> =
      settings.settings
        .map { AppUiState(loading = false, settings = it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppUiState())

    fun finishOnboarding() {
      viewModelScope.launch { settings.update { it.copy(onboardingDone = true) } }
    }

    fun setNotifications(enabled: Boolean) {
      viewModelScope.launch { settings.update { it.copy(notifications = enabled) } }
    }
  }
