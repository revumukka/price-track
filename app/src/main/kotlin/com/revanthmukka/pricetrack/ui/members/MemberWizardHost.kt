package com.revanthmukka.pricetrack.ui.members

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.ui.AccountsViewModel

/** Wizard target meaning "a new member". */
const val WIZARD_NEW = 0L

/** Who "Add the people who shop" should open: the untouched default member first, otherwise a new one. */
fun wizardTargetForAdd(accounts: List<AccountEntity>): Long = accounts.singleOrNull()?.takeIf { it.isUntouchedDefault() }?.id ?: WIZARD_NEW

/**
 * Shows the member wizard for [target] (null = hidden, [WIZARD_NEW] = add, otherwise edit that member).
 * "Add another member" restarts it fresh.
 */
@Composable
fun MemberWizardHost(
  target: Long?,
  viewModel: AccountsViewModel,
  onTarget: (Long?) -> Unit,
  onConnectCostco: (Long) -> Unit,
) {
  if (target == null) return
  val accounts by viewModel.accounts.collectAsStateWithLifecycle()
  var round by rememberSaveable { mutableIntStateOf(0) }
  val existing = if (target == WIZARD_NEW) null else accounts.firstOrNull { it.id == target }
  if (target != WIZARD_NEW && existing == null && accounts.isNotEmpty()) {
    onTarget(null)
    return
  }
  key(target, round) {
    MemberWizardDialog(
      existing = existing,
      memberCount = accounts.size,
      costcoConnected = existing?.let(viewModel::isCostcoConnected) ?: false,
      onSave = { draft -> viewModel.saveMember(existing?.id, draft) },
      onConnectCostco = { id ->
        onTarget(null)
        onConnectCostco(id)
      },
      onAddAnother = {
        round++
        onTarget(WIZARD_NEW)
      },
      onClose = { onTarget(null) },
    )
  }
}
