package com.ipcamerarecovery.pro.ui.screens

import androidx.activity.compose.BackHandler
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import com.ipcamerarecovery.pro.AppViewModel
import com.ipcamerarecovery.pro.BuildConfig
import com.ipcamerarecovery.pro.R
import com.ipcamerarecovery.pro.ui.components.*
import java.text.DateFormat
import java.util.Date

@Composable
fun MoreScreen(model: AppViewModel, isArabic: Boolean) {
    var recovery by remember { mutableStateOf(false) }
    var compare by remember { mutableStateOf(false) }
    if (recovery) {
        BackHandler { recovery = false }
        Column(Modifier.fillMaxSize()) {
            TextButton(onClick = { recovery = false }) { Text(stringResource(R.string.back)) }
            RecoveryScreen(isArabic)
        }
        return
    }
    val scans = remember(model.scanning) { model.history.load() }
    val current = LocalConfiguration.current.locales[0].language

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
        Panel {
            Text(stringResource(R.string.language))
            Chips(listOf("en", "tr", "ar"), current, { mapOf("en" to "English", "tr" to "Türkçe", "ar" to "العربية").getValue(it) }) {
                AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(it))
            }
        }
        OutlinedButton(onClick = { recovery = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.recovery)) }
        Panel {
            Text(stringResource(R.string.history), style = MaterialTheme.typography.titleMedium)
            if (scans.isEmpty()) Text(stringResource(R.string.no_history))
            for (scan in scans.take(20)) {
                Text("${DateFormat.getDateTimeInstance().format(Date(scan.time))} · ${scan.label} · ${scan.openPorts.size}")
            }
            if (scans.size > 1) {
                OutlinedButton(onClick = { compare = !compare }) { Text(stringResource(R.string.compare)) }
                if (compare) {
                    val new = scans[0].openPorts
                    val old = scans[1].openPorts
                    Text(stringResource(R.string.added) + ": " + (new.keys - old.keys).joinToString())
                    Text(stringResource(R.string.removed) + ": " + (old.keys - new.keys).joinToString())
                    Text(stringResource(R.string.changed) + ": " + new.keys.intersect(old.keys).filter { new[it] != old[it] }.joinToString())
                }
            }
        }
        Text("${stringResource(R.string.about)} ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
    }
}
