package com.revanthmukka.pricetrack.ui.receipts

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.ParsedReceiptItem
import com.revanthmukka.pricetrack.domain.normalizeItemNumber
import com.revanthmukka.pricetrack.ui.theme.Spacing

/** Validated manual entry for one receipt line. */
@Composable
fun AddItemDialog(
  onDismiss: () -> Unit,
  onAdd: (ParsedReceiptItem) -> Unit,
) {
  var number by rememberSaveable { mutableStateOf("") }
  var description by rememberSaveable { mutableStateOf("") }
  var qty by rememberSaveable { mutableStateOf("1") }
  var price by rememberSaveable { mutableStateOf("") }
  var instant by rememberSaveable { mutableStateOf("") }

  val itemNumber = normalizeItemNumber(number)
  val qtyValue = qty.toIntOrNull()
  val priceCents = Money.parseCents(price)
  val instantCents = if (instant.isBlank()) 0L else Money.parseCents(instant)
  val valid =
    itemNumber.length in 4..10 &&
      qtyValue != null &&
      qtyValue in 1..999 &&
      priceCents != null &&
      priceCents >= 0 &&
      instantCents != null &&
      instantCents >= 0

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.add_item)) },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState())) {
        OutlinedTextField(
          value = number,
          onValueChange = { number = it },
          label = { Text(stringResource(R.string.field_item_number)) },
          singleLine = true,
          isError = number.isNotEmpty() && itemNumber.length !in 4..10,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = description,
          onValueChange = { description = it },
          label = { Text(stringResource(R.string.field_description)) },
          singleLine = true,
          keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
          modifier = Modifier.fillMaxWidth(),
        )
        Row {
          OutlinedTextField(
            value = qty,
            onValueChange = { qty = it },
            label = { Text(stringResource(R.string.field_qty)) },
            singleLine = true,
            isError = qtyValue == null || qtyValue !in 1..999,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
            modifier = Modifier.weight(1f),
          )
          Spacer(Modifier.width(Spacing.sm))
          OutlinedTextField(
            value = price,
            onValueChange = { price = it },
            label = { Text(stringResource(R.string.field_unit_price)) },
            prefix = { Text("$") },
            singleLine = true,
            isError = price.isNotEmpty() && priceCents == null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
            modifier = Modifier.weight(1.4f),
          )
        }
        OutlinedTextField(
          value = instant,
          onValueChange = { instant = it },
          label = { Text(stringResource(R.string.field_instant_savings)) },
          supportingText = { Text(stringResource(R.string.field_instant_savings_help)) },
          prefix = { Text("$") },
          singleLine = true,
          isError = instantCents == null,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
          modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(Spacing.xs))
      }
    },
    confirmButton = {
      TextButton(
        enabled = valid,
        onClick = {
          onAdd(
            ParsedReceiptItem(
              itemNumber = itemNumber,
              description = description.trim().uppercase(),
              qty = qtyValue ?: 1,
              unitPriceCents = priceCents ?: 0,
              instantSavingsCents = instantCents ?: 0,
            ),
          )
        },
      ) { Text(stringResource(R.string.action_add)) }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
  )
}
