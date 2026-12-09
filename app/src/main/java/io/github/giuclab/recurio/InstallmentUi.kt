// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.giuclab.recurio

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class InstallmentDraft(
 val row: Installment,
 val amount: String = if (row.cents == 0L) "" else BigDecimal.valueOf(row.cents, 2).toPlainString(),
 val days: String = row.daysBefore.toString()
) {
 fun validated(currency: String): Installment? {
  val cents = parseCents(amount)?.takeIf { acceptsCurrencyAmount(it, currency) } ?: return null
  val advance = if (row.reminder) days.toIntOrNull()?.takeIf { it in 0..365 } ?: return null else row.daysBefore
  if (row.date.year !in 1900..2200) return null
  return row.copy(cents = cents, daysBefore = advance)
 }
}

@Composable
internal fun InstallmentFields(rows: List<InstallmentDraft>, currency: String, lang: String, update: (List<InstallmentDraft>) -> Unit) {
 val context = LocalContext.current
 val t = { key: String -> tr(lang, key) }
 val valid = rows.mapNotNull { it.validated(currency) }
 if (valid.isNotEmpty() && valid.size == rows.size) {
  val total = valid.sumOf { it.cents }
  val paid = valid.filter { it.paid }.sumOf { it.cents }
  Text("${t("planTotal")}: ${money(total, currency, lang)}")
  Text("${t("paid")}: ${money(paid, currency, lang)}")
  Text("${t("remaining")}: ${money(total - paid, currency, lang)}")
 }
 rows.forEachIndexed { index, draft -> key(draft.row.id) {
  val row = draft.row
  fun replace(value: InstallmentDraft) = update(rows.toMutableList().apply { set(index, value) })
  OutlinedCard {
   Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
     Text("${t("installment")} ${index + 1}", Modifier.weight(1f))
     TextButton(onClick = { update(rows.filterNot { it.row.id == row.id }) }) { Text(t("delete")) }
    }
    OutlinedTextField(draft.amount, { replace(draft.copy(amount = it)) }, label = { Text(t("amount")) },
     supportingText = { Text(t("amountExample")) }, singleLine = true,
     keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii), modifier = Modifier.fillMaxWidth())
    OutlinedButton(onClick = {
     DatePickerDialog(context, { _, y, m, d -> replace(draft.copy(row = row.copy(date = LocalDate.of(y, m + 1, d)))) },
      row.date.year, row.date.monthValue - 1, row.date.dayOfMonth).show()
    }) { Text("${t("date")}: ${row.date.format(dateFormat(lang))}") }
    Row(verticalAlignment = Alignment.CenterVertically) {
     Text(t("paid"), Modifier.weight(1f))
     Switch(row.paid, { replace(draft.copy(row = row.copy(paid = it))) })
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
     Text(t("reminder"), Modifier.weight(1f))
     Switch(row.reminder, { replace(draft.copy(row = row.copy(reminder = it))) })
    }
    if (row.reminder) {
     OutlinedTextField(draft.days, { replace(draft.copy(days = it)) }, label = { Text(t("days")) },
      singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
      modifier = Modifier.fillMaxWidth())
     OutlinedButton(onClick = {
      TimePickerDialog(context, { _, h, m -> replace(draft.copy(row = row.copy(hour = h, minute = m))) },
       row.hour, row.minute, true).show()
     }) { Text("${t("time")}: " + "%02d:%02d".format(row.hour, row.minute)) }
    }
   }
  }
 } }
 OutlinedButton(onClick = {
  update(rows + InstallmentDraft(Installment(date = rows.lastOrNull()?.row?.date ?: LocalDate.now(), cents = 0)))
 }, enabled = rows.size < MAX_INSTALLMENTS, modifier = Modifier.fillMaxWidth()) { Text(t("addInstallment")) }
}

private data class CalendarEntry(val parent: Payment, val date: LocalDate, val cents: Long, val paid: Boolean)

@Composable
internal fun PaymentCalendar(payments: List<Payment>, lang: String, onClose: () -> Unit, onOpen: (Payment) -> Unit) {
 var month by remember { mutableStateOf(YearMonth.now()) }
 val t = { key: String -> tr(lang, key) }
 val entries = remember(payments, month) {
  val start = month.atDay(1)
  val end = month.plusMonths(1).atDay(1)
  payments.filter { it.active }.flatMap { p ->
   if (p.isPlan) p.installments.filter { it.date >= start && it.date < end }
    .map { CalendarEntry(p, it.date, it.cents, it.paid) }
   else p.dueBetween(start, end).map { CalendarEntry(p, it, p.cents, false) }
  }.sortedWith(compareBy({ it.date }, { it.parent.name }))
 }
 AlertDialog(onDismissRequest = onClose, title = { Text(t("calendar")) }, text = {
  Column {
   Text(month.format(DateTimeFormatter.ofPattern("LLLL yyyy", Locale.forLanguageTag(lang))))
   Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    TextButton(onClick = { month = month.minusMonths(1) }) { Text(t("previousMonth")) }
    TextButton(onClick = { month = month.plusMonths(1) }) { Text(t("nextMonth")) }
   }
   if (entries.isEmpty()) Text(t("emptyCalendar"))
   LazyColumn(Modifier.heightIn(max = 350.dp)) {
    items(entries) { entry ->
     TextButton(onClick = { onOpen(entry.parent) }) {
      Column(Modifier.fillMaxWidth()) {
       Text("${entry.date.format(dateFormat(lang))} · ${entry.parent.name}")
       Text(money(entry.cents, entry.parent.currency, lang) + if (entry.paid) " · ${t("paid")}" else "")
      }
     }
    }
   }
  }
 }, confirmButton = { TextButton(onClick = onClose) { Text(t("close")) } })
}
