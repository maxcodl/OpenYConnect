package org.openyconnect.ui

import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Currency
import java.util.Locale

/** Full-height themed sheet with a title, optional header content and a search field over a list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchSheet(
    title: String, subtitle: String, query: String, onQuery: (String) -> Unit, onDismiss: () -> Unit,
    header: @Composable ColumnScope.() -> Unit = {}, list: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 1f)) {
        Column(Modifier.fillMaxHeight(0.92f).padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FilledTonalButton(onDismiss) { Text("Done") }
            }
            Spacer(Modifier.height(12.dp))
            header()
            OutlinedTextField(query, onQuery, Modifier.fillMaxWidth(), singleLine = true, shape = tileShape,
                placeholder = { Text("Search") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton({ onQuery("") }) { Icon(Icons.Rounded.Close, "Clear") } })
            Spacer(Modifier.height(8.dp))
            list()
        }
    }
}

private class AppEntry(val pkg: String, val name: String, val icon: ImageBitmap?)

/** Launchable apps with icons, loaded off the main thread. */
private suspend fun loadApps(ctx: Context): List<AppEntry> = withContext(Dispatchers.IO) {
    val pm = ctx.packageManager
    pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .distinctBy { it.activityInfo.packageName }
        .map { ri ->
            val icon = runCatching { ri.loadIcon(pm).toBitmap(96, 96).asImageBitmap() }.getOrNull()
            AppEntry(ri.activityInfo.packageName, ri.loadLabel(pm).toString(), icon)
        }
        .sortedBy { it.name.lowercase() }
}

/**
 * Which apps' notifications (and calls) go to the dash. Toggles save immediately; picked apps sort
 * to the top when the sheet opens.
 */
@Composable
fun AppPickerSheet(s: Settings, accessGranted: Boolean, onGrantAccess: () -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("bike", Context.MODE_PRIVATE) }
    val picked = remember { mutableStateListOf(*prefs.getStringSet("apps", emptySet())!!.toTypedArray()) }
    val initial = remember { picked.toSet() }
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    LaunchedEffect(Unit) { apps = loadApps(ctx).sortedByDescending { it.pkg in initial } }
    var query by remember { mutableStateOf("") }
    var onlyPicked by remember { mutableStateOf(false) }
    fun toggle(pkg: String) {
        if (pkg in picked) picked -= pkg else picked += pkg
        prefs.edit().putStringSet("apps", picked.toSet()).apply()
        s.appCount = picked.size
    }
    SearchSheet("Notification apps", "${picked.size} sending to the dash. Calls from these apps show as calls.",
        query, { query = it }, onDismiss, header = {
            if (!accessGranted) {
                Row(Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(tileShape)
                    .background(LocalStyle.current.warn.copy(alpha = 0.15f)).clickable(onClick = onGrantAccess).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.NotificationsOff, null, tint = LocalStyle.current.warn)
                    Spacer(Modifier.width(10.dp))
                    Text("Notification access is off, so nothing reaches the dash. Tap to allow.", Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                FilterChip(!onlyPicked, { onlyPicked = false }, { Text("All apps") })
                FilterChip(onlyPicked, { onlyPicked = true }, { Text("Selected (${picked.size})") })
            }
        }) {
        val list = apps
        if (list == null) Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else {
            val shown = list.filter { (!onlyPicked || it.pkg in picked) && (query.isBlank() || it.name.contains(query, true) || it.pkg.contains(query, true)) }
            if (shown.isEmpty()) Text("No apps match \"$query\".", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.fillMaxWidth()) {
                items(shown, key = { it.pkg }) { app ->
                    val on = app.pkg in picked
                    Row(Modifier.fillMaxWidth().clip(tileShape).clickable { toggle(app.pkg) }.padding(horizontal = 6.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (app.icon != null) Image(app.icon, null, Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)))
                        else Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(app.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(app.pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Switch(on, { toggle(app.pkg) })
                    }
                }
            }
        }
    }
}

/** Currency for fuel costs: the saved choice, else the SIM/network country's, else the phone locale's. */
fun currencyFor(ctx: Context, code: String): Currency = runCatching { Currency.getInstance(code) }.getOrNull()
    ?: runCatching {
        val iso = ctx.getSystemService(TelephonyManager::class.java).networkCountryIso.ifBlank {
            ctx.getSystemService(TelephonyManager::class.java).simCountryIso }
        Currency.getInstance(Locale("", iso.uppercase()))
    }.getOrNull()
    ?: runCatching { Currency.getInstance(Locale.getDefault()) }.getOrDefault(Currency.getInstance("USD"))

/** Common riding-market currencies first, then every other one. */
private val COMMON = listOf("INR", "USD", "EUR", "GBP", "AED", "SAR", "QAR", "SGD", "MYR", "IDR", "THB", "PHP", "VND",
    "PKR", "BDT", "LKR", "NPR", "JPY", "CNY", "AUD", "CAD", "BRL", "MXN", "ZAR", "NGN", "KES", "TRY")

@Composable
fun CurrencySheet(current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val all = remember {
        val others = Currency.getAvailableCurrencies().map { it.currencyCode }.filter { it !in COMMON }.sorted()
        (COMMON + others).mapNotNull { runCatching { Currency.getInstance(it) }.getOrNull() }
    }
    val auto = remember { currencyFor(ctx, "") }
    var query by remember { mutableStateOf("") }
    SearchSheet("Currency", "Used for fuel price and costs", query, { query = it }, onDismiss) {
        LazyColumn(Modifier.fillMaxWidth()) {
            if (query.isBlank()) item {
                CurrencyRow(auto.getSymbol(), "Automatic", "From your SIM country: ${auto.displayName}", current.isEmpty()) { onPick("") }
            }
            val shown = all.filter { query.isBlank() || it.currencyCode.contains(query, true) || it.displayName.contains(query, true) || it.getSymbol() == query }
            items(shown, key = { it.currencyCode }) { c ->
                CurrencyRow(c.getSymbol(), c.currencyCode, c.displayName, c.currencyCode == current) { onPick(c.currencyCode) }
            }
        }
    }
}

@Composable
private fun CurrencyRow(symbol: String, code: String, name: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(tileShape).clickable(onClick = onClick)
        .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else androidx.compose.ui.graphics.Color.Transparent)
        .padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
            Text(symbol.take(3), style = MaterialTheme.typography.titleSmall, maxLines = 1)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(code, style = MaterialTheme.typography.bodyLarge)
            Text(name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (selected) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
    }
}
