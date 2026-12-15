package com.masrofi.app.ui.add

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.masrofi.app.R
import com.masrofi.app.data.Currency
import com.masrofi.app.ui.MainViewModel
import com.masrofi.app.ui.components.ConfirmDialog
import com.masrofi.app.ui.components.CurrencyToggle
import com.masrofi.app.ui.components.categoryName
import com.masrofi.app.ui.components.lbpLabel
import com.masrofi.app.ui.components.money
import com.masrofi.app.util.Files
import com.masrofi.app.util.Fmt
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExpenseEditorScreen(main: MainViewModel, onClose: () -> Unit, vm: ExpenseEditorViewModel = viewModel()) {
    val snap by main.snapshot.collectAsStateWithLifecycle()
    val s = snap ?: return
    val ctx = LocalContext.current
    val lang = s.settings.language
    val categories = s.categories

    LaunchedEffect(categories) {
        if (categories.isNotEmpty() && categories.none { it.id == vm.categoryId }) vm.categoryId = categories.first().id
    }

    val close = { vm.discard(); onClose() }
    BackHandler { close() }

    var showDate by remember { mutableStateOf(false) }
    var showReceipt by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var pendingPhoto by rememberSaveable { mutableStateOf<String?>(null) }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val name = pendingPhoto ?: return@rememberLauncherForActivityResult
        val f = Files.receipt(ctx, name)
        if (ok && f.exists() && f.length() > 0) {
            Files.compress(f); vm.replaceReceipt(name)
        } else f.delete()
        pendingPhoto = null
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) Files.importImage(ctx, uri)?.let { vm.replaceReceipt(it) }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (vm.isEdit) R.string.edit_expense else R.string.add_expense)) },
                navigationIcon = { IconButton(onClick = close) { Icon(Icons.Default.Close, stringResource(R.string.cancel)) } },
                actions = {
                    if (vm.isEdit) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, stringResource(R.string.delete)) }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding()) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                // Amount display (always left-to-right like a calculator)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            if (vm.currency == Currency.USD) Text("$", fontSize = 32.sp, color = MaterialTheme.colorScheme.primary)
                            Text(
                                Fmt.typing(vm.raw), fontSize = 48.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                                color = if (vm.raw.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            )
                            if (vm.currency == Currency.LBP) {
                                Spacer(Modifier.width(6.dp))
                                Text(lbpLabel(), fontSize = 22.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(bottom = 8.dp))
                            }
                        }
                        if (vm.amount > 0) {
                            val other = Currency.other(vm.currency)
                            Text(
                                "≈ " + money(s.settings.convert(vm.amount, vm.currency, other), other),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                CurrencyToggle(vm.currency, vm::setCurrencyTo, Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                Spacer(Modifier.height(12.dp))
                LazyHorizontalGrid(
                    rows = GridCells.Fixed(2),
                    modifier = Modifier.fillMaxWidth().height(104.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                ) {
                    items(categories, key = { it.id }) { c ->
                        FilterChip(
                            selected = vm.categoryId == c.id,
                            onClick = { vm.categoryId = c.id },
                            label = { Text("${c.emoji}  ${categoryName(c)}", maxLines = 1) },
                            modifier = Modifier.height(44.dp),
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AssistChip(
                        onClick = { showDate = true },
                        label = { Text(if (vm.day == com.masrofi.app.domain.CycleMath.today()) stringResource(R.string.today) else Fmt.date(vm.day, lang)) },
                        leadingIcon = { Icon(Icons.Default.CalendarMonth, null) },
                    )
                    IconButton(onClick = {
                        val f = Files.newReceiptFile(ctx)
                        pendingPhoto = f.name
                        camera.launch(Files.uriFor(ctx, f))
                    }) { Icon(Icons.Default.PhotoCamera, stringResource(R.string.take_photo)) }
                    IconButton(onClick = {
                        gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }) { Icon(Icons.Default.PhotoLibrary, stringResource(R.string.pick_photo)) }
                    vm.receipt?.let { name ->
                        val bmp = remember(name) { Files.loadBitmap(Files.receipt(ctx, name), 160)?.asImageBitmap() }
                        if (bmp != null) {
                            Image(
                                bmp, stringResource(R.string.receipt), contentScale = ContentScale.Crop,
                                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).clickable { showReceipt = true },
                            )
                        }
                        IconButton(onClick = { vm.replaceReceipt(null) }) { Icon(Icons.Default.Close, stringResource(R.string.remove_photo)) }
                    }
                }
                OutlinedTextField(
                    value = vm.note, onValueChange = { vm.note = it }, singleLine = true,
                    label = { Text(stringResource(R.string.note_optional)) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
            }
            if (!WindowInsets.isImeVisible) Keypad(vm.currency == Currency.USD, vm::key)
            Button(
                onClick = {
                    // Warn when this expense pushes its category near or over its budget.
                    val r = s.current
                    val cat = categories.firstOrNull { it.id == vm.categoryId }
                    if (r != null && cat?.budget != null && r.contains(vm.day)) {
                        val st = s.settings
                        val limit = st.toMain(cat.budget, cat.budgetCurrency ?: st.mainCurrency)
                        val others = s.expensesIn(r).filter { it.categoryId == cat.id && it.id != vm.original?.id }
                            .sumOf { st.toMain(it.amount, it.currency) }
                        val after = others + st.toMain(vm.amount, vm.currency)
                        val name = categoryName(ctx, cat)
                        val msg = when {
                            after > limit -> ctx.getString(R.string.budget_alert_over, name, Fmt.money(after - limit, st.mainCurrency, ctx.getString(R.string.lbp_symbol)))
                            after >= limit * 0.8 && others < limit * 0.8 -> ctx.getString(R.string.budget_alert_near, (after / limit * 100).toInt(), name)
                            else -> null
                        }
                        if (msg != null) main.notify(msg)
                    }
                    vm.save(onClose)
                },
                enabled = vm.canSave,
                modifier = Modifier.fillMaxWidth().padding(16.dp).height(56.dp),
            ) { Text(stringResource(R.string.save), fontSize = 18.sp) }
        }
    }

    if (showDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = vm.day * 86_400_000L)
        DatePickerDialog(
            onDismissRequest = { showDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { vm.day = Math.floorDiv(it, 86_400_000L) }
                    showDate = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { showDate = false }) { Text(stringResource(R.string.cancel)) } },
        ) { DatePicker(state) }
    }

    if (showReceipt) vm.receipt?.let { ReceiptViewer(Files.receipt(ctx, it)) { showReceipt = false } }

    if (confirmDelete) {
        ConfirmDialog(
            title = stringResource(R.string.delete_expense_q), text = stringResource(R.string.delete_expense_text),
            confirm = stringResource(R.string.delete),
            onConfirm = {
                main.snapshot.value?.expenses?.firstOrNull { it.id == vm.id }?.let {
                    main.deleteExpense(it, ctx.getString(R.string.expense_deleted), ctx.getString(R.string.undo))
                }
                onClose()
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun Keypad(allowDot: Boolean, onKey: (String) -> Unit) {
    val rows = listOf(
        listOf("1", "2", "3"),
        listOf("4", "5", "6"),
        listOf("7", "8", "9"),
        listOf(if (allowDot) "." else "000", "0", "⌫"),
    )
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { k ->
                        FilledTonalButton(
                            onClick = { onKey(k) },
                            modifier = Modifier.weight(1f).height(54.dp),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            if (k == "⌫") Icon(Icons.AutoMirrored.Filled.Backspace, null)
                            else Text(k, fontSize = 24.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ReceiptViewer(file: File, onDismiss: () -> Unit) {
    val bmp = remember(file) { Files.loadBitmap(file, 2048)?.asImageBitmap() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
            if (bmp != null) Image(bmp, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth())
        }
    }
}
