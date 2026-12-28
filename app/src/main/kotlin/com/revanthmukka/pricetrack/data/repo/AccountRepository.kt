package com.revanthmukka.pricetrack.data.repo

import androidx.room.withTransaction
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.data.db.PersonEntity
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.domain.store.StoreAccountStatus
import com.revanthmukka.pricetrack.domain.store.StoreIds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** What to do with an account's receipts when the account is removed. */
sealed interface RemoveReceipts {
  data class MoveTo(
    val accountId: Long,
  ) : RemoveReceipts

  data object Delete : RemoveReceipts
}

@Singleton
class AccountRepository
  @Inject
  constructor(
    private val db: AppDatabase,
    private val matching: MatchingEngine,
    private val sessions: AccountSessions,
    private val settings: SettingsRepository,
    private val clock: Clock,
  ) {
    private val dao get() = db.accountDao()

    private val removalScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Members being removed, hidden right away and deleted once the undo time runs out. */
    private val pendingRemovals = MutableStateFlow<Map<Long, Job>>(emptyMap())

    private val _syncing = MutableStateFlow<Set<Long>>(emptySet())

    /** Store accounts with a sync running right now (the Stores tab shows "Syncing"). */
    val syncing: kotlinx.coroutines.flow.StateFlow<Set<Long>> = _syncing

    fun markSyncing(
      id: Long,
      running: Boolean,
    ) = _syncing.update { if (running) it + id else it - id }

    fun observePeople(): Flow<List<PersonEntity>> = db.personDao().observeAll()

    suspend fun people(): List<PersonEntity> = db.personDao().all()

    /** Adds a person (\"Whose card?\"), or returns the one with the same name. */
    suspend fun addPerson(name: String): Long {
      val clean = name.trim().take(40)
      require(clean.isNotEmpty()) { "Name is empty" }
      val existing = db.personDao().all()
      existing.firstOrNull { it.name.equals(clean, ignoreCase = true) }?.let { return it.id }
      return db.personDao().insert(PersonEntity(name = clean, colorIndex = existing.size % AccountPalette.SIZE))
    }

    /** Trips unchecked on the review step: deleted now, and skipped by later syncs. */
    suspend fun skipReceipts(ids: Collection<Long>) {
      if (ids.isEmpty()) return
      db.withTransaction {
        ids.forEach { id ->
          val receipt = db.receiptDao().receipt(id) ?: return@forEach
          db.personDao().skipReceipt(receipt.dedupKey, Instant.now(clock).toEpochMilli())
          db.receiptDao().deleteReceipt(receipt.id)
        }
      }
      matching.recompute()
    }

    /** Trips saved for [accountId] since [since] (the review step of the add flow). */
    suspend fun receiptsSince(
      accountId: Long,
      since: Instant,
    ) = db.receiptDao().createdSince(accountId, since)

    fun observeAccounts(): Flow<List<AccountEntity>> =
      combine(dao.observeAll(), pendingRemovals) { list, pending -> list.filter { it.id !in pending.keys } }

    /** Hides the member now and removes it after [delayMs] unless [undoRemove] is called first. */
    fun removeWithUndo(
      id: Long,
      receipts: RemoveReceipts,
      delayMs: Long = UNDO_MS,
    ) {
      val job =
        removalScope.launch {
          delay(delayMs)
          runCatching { remove(id, receipts) }
          pendingRemovals.update { it - id }
        }
      pendingRemovals.update { it + (id to job) }
    }

    fun undoRemove(id: Long) {
      pendingRemovals.value[id]?.cancel()
      pendingRemovals.update { it - id }
    }

    /** Costco sign-in looks connected: the last import for this member worked and it wasn't signed out. */
    fun isCostcoConnected(account: AccountEntity): Boolean = account.store == StoreIds.COSTCO && account.lastSyncAt != null && account.lastSyncOk

    suspend fun all(): List<AccountEntity> = ensureDefault()

    suspend fun get(id: Long): AccountEntity? = dao.get(id)

    /** Guarantees at least one account exists (fresh installs get "Primary" from the DB callback too). */
    suspend fun ensureDefault(): List<AccountEntity> {
      val current = dao.all()
      if (current.isNotEmpty()) return inheritLegacySyncTime(current)
      dao.insert(
        AccountEntity(
          id = AccountEntity.DEFAULT_ID,
          label = "Primary",
          colorIndex = 0,
          role = MembershipRole.PRIMARY,
          sortOrder = 0,
          createdAt = Instant.now(clock),
        ),
      )
      return dao.all()
    }

    /** After a 1.0.x upgrade, Primary shows the app-wide receipt sync time that 1.0.x recorded. */
    private suspend fun inheritLegacySyncTime(current: List<AccountEntity>): List<AccountEntity> {
      val primary = current.firstOrNull { it.id == AccountEntity.DEFAULT_ID } ?: return current
      if (primary.lastSyncAt != null) return current
      val legacy = settings.currentStatus().lastReceiptSyncAt ?: return current
      dao.update(primary.copy(lastSyncAt = legacy, lastSyncMessage = settings.currentStatus().lastReceiptSyncMessage.take(300)))
      return dao.all()
    }

    suspend fun add(
      label: String,
      role: MembershipRole?,
      colorIndex: Int? = null,
      membershipNumber: String = "",
      store: String = StoreIds.COSTCO,
      ownerPersonId: Long? = null,
      barcodeFormat: String = "CODE_128",
    ): Long {
      val existing = dao.all()
      val owner = ownerPersonId?.let { id -> db.personDao().all().firstOrNull { it.id == id } }
      val id =
        dao.insert(
          AccountEntity(
            label = label.trim().ifEmpty { owner?.name ?: "Member ${existing.size + 1}" }.take(40),
            colorIndex = colorIndex ?: owner?.colorIndex ?: (existing.size % AccountPalette.SIZE),
            role = role,
            sortOrder = dao.nextSortOrder(),
            membershipNumber = membershipNumber.filter(Char::isDigit).take(20),
            createdAt = Instant.now(clock),
            store = store,
            ownerPersonId = owner?.id,
            barcodeFormat = barcodeFormat.ifBlank { "CODE_128" },
            status = StoreAccountStatus.CARD_ONLY.name,
          ),
        )
      dao.get(id)?.let { dao.update(it.copy(webProfileName = sessions.profileName(id))) }
      return id
    }

    /**
     * The store account a new \"Add <store>\" flow should fill in: the untouched default Costco row a
     * fresh install starts with (no card, never synced, no receipts), so it is not duplicated.
     */
    suspend fun reusableDefault(store: String): AccountEntity? {
      val first = dao.get(AccountEntity.DEFAULT_ID) ?: return null
      val untouched = first.store == store && first.membershipNumber.isBlank() && first.lastSyncAt == null
      return first.takeIf { untouched && receiptCount(it.id) == 0 }
    }

    suspend fun setStatus(
      id: Long,
      status: StoreAccountStatus,
    ) {
      val account = dao.get(id) ?: return
      if (account.status != status.name) dao.update(account.copy(status = status.name))
    }

    suspend fun update(account: AccountEntity) {
      dao.update(account.copy(label = account.label.trim().ifEmpty { "Member" }.take(40), membershipNumber = account.membershipNumber.filter(Char::isDigit).take(20)))
    }

    /** Moves an account one step up (-1) or down (+1) in the list. */
    suspend fun move(
      id: Long,
      direction: Int,
    ) {
      db.withTransaction {
        val list = dao.all().toMutableList()
        val index = list.indexOfFirst { it.id == id }
        val target = index + direction
        if (index < 0 || target !in list.indices) return@withTransaction
        val item = list.removeAt(index)
        list.add(target, item)
        dao.updateAll(list.mapIndexed { i, a -> a.copy(sortOrder = i) })
      }
    }

    /** Where a full-history import got to (oldest receipt date, and whether Costco had nothing older). */
    suspend fun recordHistory(
      id: Long,
      oldest: java.time.LocalDate?,
      complete: Boolean,
    ) {
      val account = dao.get(id) ?: return
      val from = listOfNotNull(oldest, account.historyFrom).minOrNull()
      dao.update(account.copy(historyFrom = from, historyComplete = account.historyComplete || complete))
    }

    /** "Re-import full history": the next sync of this member reads the whole account again. */
    suspend fun resetHistory(id: Long) {
      val account = dao.get(id) ?: return
      dao.update(account.copy(historyFrom = null, historyComplete = false))
    }

    /** [status] null keeps the saved status (the store screen derives one from [ok]). */
    suspend fun recordSync(
      id: Long,
      ok: Boolean,
      message: String,
      status: com.revanthmukka.pricetrack.domain.store.StoreAccountStatus? = null,
    ) {
      val account = dao.get(id) ?: return
      // A failure without a known cause (offline, busy) keeps the saved status.
      val saved = status?.name ?: if (ok) StoreAccountStatus.CONNECTED.name else account.status
      dao.update(account.copy(lastSyncAt = Instant.now(clock), lastSyncOk = ok, lastSyncMessage = message.take(300), status = saved))
    }

    /**
     * A card number seen in this member's Costco receipts. It is only suggested (Settings asks
     * before saving it), and never replaces a number the user typed.
     */
    suspend fun learnMembershipNumber(
      id: Long,
      number: String,
    ) {
      val account = dao.get(id) ?: return
      val digits = number.filter(Char::isDigit)
      if (account.membershipNumber.isBlank() && digits.length >= 6) settings.setCardSuggestion(id, digits.take(20))
    }

    suspend fun acceptCardSuggestion(
      id: Long,
      number: String,
    ) {
      val account = dao.get(id) ?: return
      dao.update(account.copy(membershipNumber = number.filter(Char::isDigit).take(20)))
      settings.setCardSuggestion(id, null)
    }

    suspend fun dismissCardSuggestion(id: Long) = settings.setCardSuggestion(id, null)

    suspend fun markReminded(id: Long) {
      val account = dao.get(id) ?: return
      dao.update(account.copy(lastReminderAt = Instant.now(clock)))
    }

    /**
     * Signs this account out of its store site: clears its cookies and storage, then deletes its WebView
     * profile (recreated empty on the next sync). Other accounts stay signed in.
     */
    suspend fun signOut(id: Long) {
      sessions.delete(id)
      val account = dao.get(id) ?: return
      dao.update(account.copy(lastSyncOk = false, lastSyncMessage = "Signed out", status = StoreAccountStatus.NEEDS_SIGN_IN.name))
    }

    suspend fun receiptCount(id: Long): Int = db.receiptDao().countForAccount(id)

    suspend fun remove(
      id: Long,
      receipts: RemoveReceipts,
    ) {
      db.withTransaction {
        val remaining = dao.all().filter { it.id != id }
        require(remaining.isNotEmpty()) { "Keep at least one member." }
        when (receipts) {
          is RemoveReceipts.MoveTo -> db.receiptDao().moveAccount(id, receipts.accountId)
          RemoveReceipts.Delete -> db.receiptDao().deleteForAccount(id)
        }
        dao.delete(id)
        dao.updateAll(remaining.mapIndexed { i, a -> a.copy(sortOrder = i) })
      }
      sessions.delete(id)
      matching.recompute()
    }
  }

private const val UNDO_MS = 6_000L

/** Eight distinguishable account colors (Material tonal pairs are derived in the UI). */
object AccountPalette {
  const val SIZE = 8
  val colors: List<Long> =
    listOf(0xFF005BAC, 0xFFC0182B, 0xFF1B6D3A, 0xFF7B4FA0, 0xFFB35C00, 0xFF00838F, 0xFF6D4C41, 0xFF455A64)

  fun color(index: Int): Long = colors[((index % SIZE) + SIZE) % SIZE]
}
