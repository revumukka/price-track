package com.revanthmukka.pricetrack.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.revanthmukka.pricetrack.data.intake.IntakeInbox
import com.revanthmukka.pricetrack.data.intake.SharedPayload
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Things that arrive from outside the current screen: shared content, notification taps, results to announce. */
@HiltViewModel
class ExternalRequestsViewModel
  @Inject
  constructor(
    private val inbox: IntakeInbox,
  ) : ViewModel() {
    val shared: StateFlow<SharedPayload?> = inbox.payload
    val openRequest: StateFlow<String?> = inbox.openRequest

    private val messages = Channel<String>(Channel.BUFFERED)
    val announcements: Flow<String> = messages.receiveAsFlow()

    fun consumeOpenRequest() = inbox.requestOpen(null)

    fun announce(message: String) {
      viewModelScope.launch { messages.send(message) }
    }
  }
