// SPDX-FileCopyrightText: 2026 Jean-Cyril Poiraud <jclgms@gmail.com>
// SPDX-License-Identifier: AGPL-3.0-only
package com.jclg.cryptowallettracker.data

import java.math.BigDecimal
import java.math.BigInteger
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private val symbols = DecimalFormatSymbols(Locale.FRANCE)

/** Montant en unités de la crypto (6 décimales au-dessus de 1, 8 en dessous, notation scientifique pour la poussière). */
fun Double.coinAmount(): String = when {
    this == 0.0 -> "0"
    // En dessous du satoshi, un arrondi afficherait « 0 » : notation scientifique.
    abs(this) < 0.00000001 -> DecimalFormat("0.####E0", symbols).format(this)
    abs(this) < 1 -> DecimalFormat("0.########", symbols).format(this)
    else -> DecimalFormat("#,##0.######", symbols).format(this)
}

fun Double.money(currency: Currency): String = when (currency) {
    Currency.BTC, Currency.ETH ->
        DecimalFormat("#,##0.######", symbols).format(this) + " " + currency.symbol

    Currency.JPY -> DecimalFormat("#,##0", symbols).format(this) + " " + currency.symbol
    else -> DecimalFormat("#,##0.00", symbols).format(this) + " " + currency.symbol
}

fun Double.percent(): String = (if (this >= 0) "+" else "") + DecimalFormat("0.00", symbols).format(this) + " %"

/** Format court pour les axes : 65,1 k€, 1,2 M$, 0,00042 BTC. */
fun Double.compactMoney(currency: Currency): String {
    if (currency.crypto) return DecimalFormat("0.####", symbols).format(this)
    val value = abs(this)
    val number = when {
        value >= 1_000_000 -> DecimalFormat("0.#", symbols).format(this / 1_000_000) + " M"
        value >= 1_000 -> DecimalFormat("0.#", symbols).format(this / 1_000) + " k"
        else -> DecimalFormat("0.##", symbols).format(this)
    }
    return number + currency.symbol
}

fun Long.dateFr(): String =
    if (this <= 0) "—" else SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.FRANCE).format(Date(this))

fun Long.dateShort(): String =
    if (this <= 0) "—" else SimpleDateFormat("dd/MM/yy", Locale.FRANCE).format(Date(this))

fun Long.dateTimeShort(): String =
    if (this <= 0) "—" else SimpleDateFormat("dd/MM HH:mm", Locale.FRANCE).format(Date(this))

fun parseIso(value: String?): Long =
    if (value == null) 0L else runCatching { Instant.parse(value).toEpochMilli() }.getOrDefault(0L)

/** Entier minimal d'une chaîne (wei, lamports, satoshis…) vers l'unité affichée. */
internal fun BigInteger.units(decimals: Int): Double =
    BigDecimal(this).movePointLeft(decimals).toDouble()
