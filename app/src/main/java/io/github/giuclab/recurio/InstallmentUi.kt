// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.giuclab.recurio

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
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

@Composable
internal fun InstallmentGenerator(
 firstDate: LocalDate, currency: String, lang: String, available: Int,
 defaults: Installment, onGenerate: (List<Installment>) -> Unit
) {
 if (available == 0) return
 val context = LocalContext.current
 val t = { key: String -> tr(lang, key) }
 var date by remember(firstDate) { mutableStateOf(firstDate) }
 var amount by remember { mutableStateOf("") }
 var count by remember { mutableStateOf("") }
 var frequency by remember { mutableStateOf(Cycle.MONTHLY) }
 var menu by remember { mutableStateOf(false) }
 var error by remember { mutableStateOf(false) }
 OutlinedCard {
  Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
   Text(t("generateInstallments"), style = MaterialTheme.typography.titleMedium)
   Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    OutlinedTextField(amount, { amount = it; error = false },
     label = { Text(t("installmentAmount")) }, singleLine = true,
     keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
    OutlinedTextField(count, { count = it; error = false },
     label = { Text(t("installmentCount")) }, singleLine = true,
     keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
   }
   OutlinedButton(onClick = {
    DatePickerDialog(context, { _, y, m, d -> date = LocalDate.of(y, m + 1, d); error = false },
     date.year, date.monthValue - 1, date.dayOfMonth).show()
   }) { Text(t("firstInstallment") + " · " + date.format(dateFormat(lang))) }
   Box {
    OutlinedButton(onClick = { menu = true }) { Text(t(frequency.name) + " ▾") }
    DropdownMenu(menu, { menu = false }) {
     installmentFrequencies.forEach { option ->
      DropdownMenuItem(text = { Text(t(option.name)) }, onClick = {
       frequency = option; menu = false; error = false
      })
     }
    }
   }
   val cents = parseCents(amount.replace(',', '.'))
   val number = count.toIntOrNull()
   if (cents != null && number != null && number in 1..available && acceptsCurrencyAmount(cents, currency)) {
    Text(t("estimatedPlanTotal") + " · " + money(cents * number, currency, lang))
   }
   Text(t("estimateHelp"), style = MaterialTheme.typography.bodySmall)
   if (error) Text(t("invalidGeneration") + " (1–$available)", color = MaterialTheme.colorScheme.error)
   Button(onClick = {
    val result = if (cents != null && number != null && number in 1..available)
     generateInstallments(defaults.copy(date = date, cents = cents), number, frequency, currency)
    else null
    if (result == null) error = true
    else {
     onGenerate(result)
     count = ""
    }
   }) { Text(t("addGeneratedInstallments")) }
  }
 }
}

@Composable
internal fun CopyReference(reference: String, lang: String) {
 val context = LocalContext.current
 TextButton(onClick = {
  context.getSystemService(ClipboardManager::class.java).setPrimaryClip(
   ClipData.newPlainText(tr(lang, "paymentReference"), reference))
  if (android.os.Build.VERSION.SDK_INT < 33) Toast.makeText(context, tr(lang, "referenceCopied"), Toast.LENGTH_SHORT).show()
 }) { Text(tr(lang, "copyReference")) }
}

@Composable
internal fun InstallmentSummary(p: Payment, lang: String, onClose: () -> Unit,
 onEdit: () -> Unit, canEdit: Boolean, onOpenLink: () -> Unit) {
 val t = { key: String -> tr(lang, key) }
 AlertDialog(onDismissRequest = onClose, title = { Text(p.name) }, text = {
  LazyColumn(Modifier.heightIn(max = 400.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
   item {
    Text(t("planTotal") + " · " + money(p.cents, p.currency, lang))
    Text(t("paid") + " · " + money(p.paidCents, p.currency, lang))
    Text(t("remaining") + " · " + money(p.cents - p.paidCents, p.currency, lang))
    if (!p.active) Text(t("paused"))
    if (p.reference.isNotBlank()) {
     Text(t("paymentReference"), style = MaterialTheme.typography.labelLarge)
     Text(p.reference)
     CopyReference(p.reference, lang)
    }
    if (p.link.isNotBlank()) TextButton(onClick = onOpenLink) { Text(t("open")) }
   }
   items(p.installments.sortedBy { it.date }, key = { it.id }) { row ->
    HorizontalDivider()
    Text(row.date.format(dateFormat(lang)) + " · " + money(row.cents, p.currency, lang))
    Text(t(if (row.paid) "paid" else "unpaid"), style = MaterialTheme.typography.bodySmall)
   }
  }
 }, confirmButton = { TextButton(onClick = onEdit, enabled = canEdit) { Text(t("editShort")) } },
 dismissButton = { TextButton(onClick = onClose) { Text(t("close")) } })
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
