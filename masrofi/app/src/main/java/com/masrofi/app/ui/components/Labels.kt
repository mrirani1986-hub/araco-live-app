package com.masrofi.app.ui.components

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.masrofi.app.R
import com.masrofi.app.data.Category
import com.masrofi.app.data.Currency
import com.masrofi.app.util.Fmt

private val catNames = mapOf(
    "rent" to R.string.cat_rent,
    "electricity" to R.string.cat_electricity,
    "generator" to R.string.cat_generator,
    "internet" to R.string.cat_internet,
    "phone" to R.string.cat_phone,
    "water" to R.string.cat_water,
    "fuel" to R.string.cat_fuel,
    "groceries" to R.string.cat_groceries,
    "restaurants" to R.string.cat_restaurants,
    "transport" to R.string.cat_transport,
    "health" to R.string.cat_health,
    "family" to R.string.cat_family,
    "debts" to R.string.cat_debts,
    "shopping" to R.string.cat_shopping,
    "other" to R.string.cat_other,
)

fun categoryName(ctx: Context, c: Category): String =
    c.name?.takeIf { it.isNotBlank() } ?: c.key?.let { catNames[it] }?.let { ctx.getString(it) } ?: "?"

@Composable
fun categoryName(c: Category?): String {
    if (c == null) return stringResource(R.string.cat_other)
    return categoryName(LocalContext.current, c)
}

@Composable
fun lbpLabel() = stringResource(R.string.lbp_symbol)

@Composable
fun currencyLabel(c: String) = if (c == Currency.USD) stringResource(R.string.usd) else stringResource(R.string.lbp)

@Composable
/** Wrapped in a left-to-right isolate so "$1,234" keeps its order inside Arabic sentences. */
fun money(amount: Double, currency: String): String = "\u2066" + Fmt.money(amount, currency, lbpLabel()) + "\u2069"
