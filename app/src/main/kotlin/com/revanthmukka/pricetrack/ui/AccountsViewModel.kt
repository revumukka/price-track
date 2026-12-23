package com.revanthmukka.pricetrack.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.data.repo.AccountRepository
import com.revanthmukka.pricetrack.data.repo.AccountSessions
import com.revanthmukka.pricetrack.data.repo.RemoveReceipts
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Costco accounts (one per costco.com login) shared by onboarding, Settings and the sync picker. */
@HiltViewModel
class AccountsViewModel
  @Inject
  constructor(
    private val repo: AccountRepository,
    private val sessions: AccountSessions,
  ) : ViewModel() {
    val accounts: StateFlow<List<AccountEntity>> =
      repo.observeAccounts().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val isolatedSessions: Boolean get() = sessions.isolated

    private val messages = Channel<String>(Channel.BUFFERED)
    val messageFlow = messages.receiveAsFlow()

    init {
      viewModelScope.launch { repo.ensureDefault() }
    }

    fun add(
      label: String,
      role: MembershipRole?,
      colorIndex: Int,
      membershipNumber: String,
    ) {
      viewModelScope.launch {
        repo.add(label, role, colorIndex, membershipNumber)
        messages.send("Added $label")
      }
    }

    fun update(account: AccountEntity) {
      viewModelScope.launch { repo.update(account) }
    }

    fun move(
      id: Long,
      direction: Int,
    ) {
      viewModelScope.launch { repo.move(id, direction) }
    }

    fun signOut(account: AccountEntity) {
      repo.signOut(account.id)
      viewModelScope.launch { messages.send("Signed ${account.label} out of costco.com") }
    }

    suspend fun receiptCount(id: Long): Int = repo.receiptCount(id)

    fun remove(
      account: AccountEntity,
      receipts: RemoveReceipts,
    ) {
      viewModelScope.launch {
        runCatching { repo.remove(account.id, receipts) }
          .onSuccess { messages.send("Removed ${account.label}") }
          .onFailure { messages.send(it.message ?: "Couldn't remove that account") }
      }
    }
  }
