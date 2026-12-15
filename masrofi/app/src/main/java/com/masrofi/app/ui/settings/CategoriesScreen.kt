package com.masrofi.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.masrofi.app.R
import com.masrofi.app.data.Category
import com.masrofi.app.data.DefaultCategories
import com.masrofi.app.ui.MainViewModel
import com.masrofi.app.ui.components.CategoryBadge
import com.masrofi.app.ui.components.ConfirmDialog
import com.masrofi.app.ui.components.categoryName
import com.masrofi.app.ui.components.CurrencyToggle
import com.masrofi.app.ui.components.NumberField
import com.masrofi.app.ui.components.money
import com.masrofi.app.util.Fmt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoriesScreen(vm: MainViewModel, nav: NavController) {
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val s = snap ?: return
    var editing by remember { mutableStateOf<Category?>(null) }
    var showEditor by remember { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.categories)) },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
            )
        },
        floatingActionButton = { FloatingActionButton(onClick = { editing = null; showEditor = true }) { Icon(Icons.Default.Add, null) } },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(bottom = 96.dp)) {
            items(s.categories, key = { it.id }) { c ->
                ListItem(
                    headlineContent = { Text(categoryName(c)) },
                    supportingContent = c.budget?.let { b ->
                        { Text(stringResource(R.string.budget_per_cycle, money(b, c.budgetCurrency ?: s.settings.mainCurrency))) }
                    },
                    leadingContent = { CategoryBadge(c) },
                    modifier = Modifier.clickable { editing = c; showEditor = true },
                )
            }
        }
    }
    if (showEditor) {
        CategoryDialog(
            existing = editing, mainCurrency = s.settings.mainCurrency, nextOrder = (s.categories.maxOfOrNull { it.sortOrder } ?: 0) + 1,
            onSave = { vm.saveCategory(it) }, onDelete = { vm.deleteCategory(it) }, onDismiss = { showEditor = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryDialog(existing: Category?, mainCurrency: String, nextOrder: Int, onSave: (Category) -> Unit, onDelete: (Category) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(existing?.let { categoryName(ctx, it) } ?: "") }
    var emoji by remember { mutableStateOf(existing?.emoji ?: DefaultCategories.emojiChoices.first()) }
    var color by remember { mutableLongStateOf(existing?.color ?: DefaultCategories.colorChoices.first()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var budget by remember { mutableStateOf(existing?.budget?.let { Fmt.number(it, existing.budgetCurrency ?: mainCurrency).replace(",", "") } ?: "") }
    var budgetCurrency by remember { mutableStateOf(existing?.budgetCurrency ?: mainCurrency) }
    val budgetValue = Fmt.parse(budget)?.takeIf { it > 0 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (existing == null) R.string.add_category else R.string.edit_category)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                NumberField(budget, { budget = it }, stringResource(R.string.budget_hint), Modifier.fillMaxWidth())
                if (budget.isNotBlank()) CurrencyToggle(budgetCurrency, { budgetCurrency = it }, Modifier.fillMaxWidth())
                Text(stringResource(R.string.icon), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    DefaultCategories.emojiChoices.forEach { e ->
                        Box(
                            Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))
                                .background(if (e == emoji) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                .clickable { emoji = e },
                            contentAlignment = Alignment.Center,
                        ) { Text(e, fontSize = 22.sp) }
                    }
                }
                Text(stringResource(R.string.color), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DefaultCategories.colorChoices.forEach { c ->
                        Box(
                            Modifier.size(36.dp).clip(CircleShape).background(Color(c))
                                .border(if (c == color) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                .clickable { color = c },
                            contentAlignment = Alignment.Center,
                        ) { if (c == color) Icon(Icons.Default.Check, null, tint = Color.White) }
                    }
                }
                CategoryBadge(Category(emoji = emoji, color = color), 48)
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && (budget.isBlank() || budgetValue != null), onClick = {
                val base = existing ?: Category(emoji = emoji, color = color, sortOrder = nextOrder)
                // Keep the default (translatable) name unless the user actually renamed it.
                val defaultName = existing?.let { if (it.key != null) categoryName(ctx, it.copy(name = null)) else null }
                val newName = name.trim().takeIf { it != defaultName }
                onSave(base.copy(name = newName, emoji = emoji, color = color, budget = budgetValue, budgetCurrency = budgetValue?.let { budgetCurrency }))
                onDismiss()
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            if (existing != null && existing.key != "other") {
                TextButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            } else TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
    if (confirmDelete && existing != null) {
        ConfirmDialog(
            stringResource(R.string.delete_category_q), stringResource(R.string.delete_category_text), stringResource(R.string.delete),
            onConfirm = { onDelete(existing); onDismiss() }, onDismiss = { confirmDelete = false },
        )
    }
}
