// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.giuclab.recurio

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class InstallmentTest {
 private val start = LocalDate.of(2027, 1, 1)
 private val rows = listOf(
  Installment(date = start.plusDays(2), cents = 1000, paid = true),
  Installment(date = start.plusDays(5), cents = 2345, daysBefore = 2, hour = 17),
  Installment(date = start.plusDays(5), cents = 987, reminder = false),
  Installment(date = start.plusMonths(1), cents = 345, daysBefore = 0, hour = 8, minute = 30)
 )
 private val plan = Payment(name = "Computer", cents = rows.sumOf { it.cents }, anchor = rows.first().date,
  cycle = Cycle.INSTALLMENTS, installments = rows)

 @Test fun totalsUseUnpaidAmountsAndKeepSameDayInstallments() {
  assertEquals(1000L, plan.paidCents)
  assertEquals(3677L, plan.cents - plan.paidCents)
  assertEquals(mapOf("EUR" to 3332L), totalsByCurrency(listOf(plan), start, start.plusMonths(1)))
  assertEquals(listOf(rows[0].date, rows[1].date, rows[2].date), plan.dueBetween(start, start.plusMonths(1)))
  assertEquals(rows[1].date, plan.nextOnOrAfter(start))
 }

 @Test fun reminderTimesAndIdentityAreIndependent() {
  val now = start.atStartOfDay(ZoneOffset.UTC)
  val reminders = plan.scheduledPayments().mapNotNull { it.nextReminder(now) }
  assertEquals(listOf(start.plusDays(3).atTime(17, 0).atZone(ZoneOffset.UTC),
   start.plusMonths(1).atTime(8, 30).atZone(ZoneOffset.UTC)), reminders)
  assertEquals(3, plan.scheduledPayments().map { it.id }.distinct().size)
  assertTrue(plan.copy(active = false).scheduledPayments().all { it.nextReminder(now) == null })
 }

 @Test fun encryptedBackupRoundTripsPlansAndLegacyPaymentsTogether() {
  val legacy = Payment(id = "legacy", name = "Hosting", cents = 991, anchor = start)
  val payments = listOf(plan, legacy)
  val pass = "installment test password".toCharArray()
  assertEquals(payments, Backup.decrypt(Backup.encrypt(payments, pass), pass))
 }
}
