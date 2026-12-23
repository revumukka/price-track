package com.revanthmukka.pricetrack.data.repo

import androidx.room.withTransaction
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import kotlinx.coroutines.flow.Flow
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

    fun observeAccounts(): Flow<List<AccountEntity>> = dao.observeAll()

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
    ): Long {
      val existing = dao.all()
      return dao.insert(
        AccountEntity(
          label = label.trim().ifEmpty { "Member ${existing.size + 1}" }.take(40),
          colorIndex = colorIndex ?: (existing.size % AccountPalette.SIZE),
          role = role,
          sortOrder = dao.nextSortOrder(),
          membershipNumber = membershipNumber.filter(Char::isDigit).take(20),
          createdAt = Instant.now(clock),
        ),
      )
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

    suspend fun recordSync(
      id: Long,
      ok: Boolean,
      message: String,
    ) {
      val account = dao.get(id) ?: return
      dao.update(account.copy(lastSyncAt = Instant.now(clock), lastSyncOk = ok, lastSyncMessage = message.take(300)))
    }

    /** Learns the membership number from the signed-in page, without overwriting one the user typed. */
    suspend fun learnMembershipNumber(
      id: Long,
      number: String,
    ) {
      val account = dao.get(id) ?: return
      val digits = number.filter(Char::isDigit)
      if (account.membershipNumber.isBlank() && digits.length >= 6) dao.update(account.copy(membershipNumber = digits.take(20)))
    }

    suspend fun markReminded(id: Long) {
      val account = dao.get(id) ?: return
      dao.update(account.copy(lastReminderAt = Instant.now(clock)))
    }

    /**
     * Signs this account out of costco.com: clears its cookies and storage, then deletes its WebView
     * profile (recreated empty on the next sync). Other accounts stay signed in.
     */
    fun signOut(id: Long) = sessions.delete(id)

    suspend fun receiptCount(id: Long): Int = db.receiptDao().countForAccount(id)

    suspend fun remove(
      id: Long,
      receipts: RemoveReceipts,
    ) {
      db.withTransaction {
        val remaining = dao.all().filter { it.id != id }
        require(remaining.isNotEmpty()) { "Keep at least one account." }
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

/** Eight distinguishable account colors (Material tonal pairs are derived in the UI). */
object AccountPalette {
  const val SIZE = 8
  val colors: List<Long> =
    listOf(0xFF005BAC, 0xFFC0182B, 0xFF1B6D3A, 0xFF7B4FA0, 0xFFB35C00, 0xFF00838F, 0xFF6D4C41, 0xFF455A64)

  fun color(index: Int): Long = colors[((index % SIZE) + SIZE) % SIZE]
}
