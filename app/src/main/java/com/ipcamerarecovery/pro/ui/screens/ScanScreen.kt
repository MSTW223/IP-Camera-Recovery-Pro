package com.ipcamerarecovery.pro.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ipcamerarecovery.pro.AppViewModel
import com.ipcamerarecovery.pro.R
import com.ipcamerarecovery.pro.core.Host
import com.ipcamerarecovery.pro.core.ScanMode
import com.ipcamerarecovery.pro.ui.components.*

@Composable
fun ScanScreen(model: AppViewModel, onOpenCamera: (String) -> Unit) {
    var mode by remember { mutableStateOf(ScanMode.CAMERA) }
    var custom by remember { mutableStateOf("1-1000") }
    var authorized by remember { mutableStateOf(false) }
    val hosts = model.hosts

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        item {
            Panel {
                Field(R.string.targets, model.targets, { model.targets = it })
                Chips(ScanMode.values().toList(), mode, {
                    stringResource(
                        when (it) {
                            ScanMode.DISCOVERY -> R.string.mode_discovery
                            ScanMode.CAMERA -> R.string.mode_camera
                            ScanMode.TOP100 -> R.string.mode_top100
                            ScanMode.CUSTOM -> R.string.mode_custom
                            ScanMode.FULL -> R.string.mode_full
                            ScanMode.UDP -> R.string.mode_udp
                        },
                    )
                }) {
                    mode = it
                    custom = if (it == ScanMode.UDP) "" else "1-1000"
                }
                if (mode == ScanMode.CUSTOM || mode == ScanMode.UDP) Field(R.string.ports, custom, { custom = it })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = authorized, onCheckedChange = { authorized = it })
                    Text(stringResource(R.string.authorized))
                }
                if (model.scanning) {
                    Text(stringResource(if (model.discovering) R.string.discovering else R.string.scanning) + " ${model.done} / ${model.total}")
                    LinearProgressIndicator(
                        progress = if (model.total > 0) model.done.toFloat() / model.total else 0f,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(onClick = { model.stopScan() }) { Text(stringResource(R.string.stop)) }
                } else {
                    Button(onClick = { model.startScan(mode, custom) }, enabled = authorized, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.start))
                    }
                }
                if (model.scanError.isNotEmpty()) Text(model.scanError, color = MaterialTheme.colorScheme.error)
            }
        }
        if (hosts != null) {
            item {
                if (hosts.isEmpty()) Text(stringResource(R.string.no_devices))
                else ExportButtons("scan", { csv(hosts) }, { report(hosts) })
                Text(stringResource(R.string.mac_note), style = MaterialTheme.typography.bodySmall)
            }
            items(hosts, key = { it.ip }) { host ->
                Panel {
                    Text("${host.ip}  ${host.hostname}", style = MaterialTheme.typography.titleMedium)
                    Text("${host.type} · ${host.method}" + (host.responseMs?.let { " · $it ms" } ?: ""))
                    for (p in host.ports.filter { it.state == "OPEN" || host.ports.size <= 16 }) {
                        Text("${p.protocol}/${p.port}  ${p.state}  ${p.service}  ${p.banner}", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { onOpenCamera(host.ip) }) { Text(stringResource(R.string.open_camera)) }
                }
            }
        }
    }
}

private fun csv(hosts: List<Host>): String = buildString {
    appendLine(csvRow("ip", "hostname", "type", "method", "protocol", "port", "state", "service", "banner"))
    for (h in hosts) {
        if (h.ports.isEmpty()) appendLine(csvRow(h.ip, h.hostname, h.type, h.method))
        for (p in h.ports) appendLine(csvRow(h.ip, h.hostname, h.type, h.method, p.protocol, p.port, p.state, p.service, p.banner))
    }
}

private fun report(hosts: List<Host>): String = buildString {
    appendLine("IP Camera Recovery Pro")
    for (h in hosts) {
        appendLine("\n${h.ip}  ${h.hostname}  ${h.type}  (${h.method})")
        for (p in h.ports) appendLine("  ${p.protocol}/${p.port}  ${p.state}  ${p.service}  ${p.banner}")
    }
}
