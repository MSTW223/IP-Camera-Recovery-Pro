package com.ipcamerarecovery.pro.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ipcamerarecovery.pro.AppViewModel
import com.ipcamerarecovery.pro.R
import com.ipcamerarecovery.pro.core.Device
import com.ipcamerarecovery.pro.core.ScanMode
import com.ipcamerarecovery.pro.ui.components.*

@Composable
fun ScanScreen(model: AppViewModel, onOpenCamera: (String) -> Unit) {
    var mode by rememberSaveable { mutableStateOf(ScanMode.CAMERA) }
    var custom by rememberSaveable { mutableStateOf("1-1000") }
    var authorized by rememberSaveable { mutableStateOf(false) }
    var identify by rememberSaveable { mutableStateOf(true) }
    var selected by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val devices = model.devices

    val device = devices?.firstOrNull { it.ip == selected }
    if (device != null) {
        DeviceDetailScreen(device, { selected = "" }, onOpenCamera)
        return
    }

    ScanResults(devices, model.filter, { selected = it.ip }, listState) {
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = identify, onCheckedChange = { identify = it }, enabled = !model.scanning)
                    Text(stringResource(R.string.identify_option))
                }
                if (model.scanning) {
                    Text(
                        if (model.identifying) stringResource(R.string.identifying)
                        else stringResource(if (model.discovering) R.string.discovering else R.string.scanning) + " ${model.done} / ${model.total}",
                    )
                    LinearProgressIndicator(
                        progress = if (model.total > 0) model.done.toFloat() / model.total else 0f,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(onClick = { model.stopScan() }) { Text(stringResource(R.string.stop)) }
                } else {
                    Button(onClick = { model.startScan(mode, custom, identify) }, enabled = authorized, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.start))
                    }
                }
                if (model.scanError.isNotEmpty()) Text(model.scanError, color = MaterialTheme.colorScheme.error)
            }
        }
        if (devices != null) {
            if (devices.isEmpty()) {
                if (!model.scanning) Text(stringResource(R.string.no_devices))
            } else if (!model.scanning) {
                ExportButtons("scan", { csv(devices) }, { report(devices) })
            }
        }
    }
}

// the CSV keeps every port state for diagnostics; the printed report lists open ports only
private fun csv(devices: List<Device>): String = buildString {
    appendLine(csvRow("ip", "hostname", "type", "confidence", "manufacturer", "method", "protocol", "port", "state", "service", "banner"))
    for (d in devices) {
        val id = d.identification
        val head = arrayOf<Any?>(d.ip, d.host.hostname, id.type, id.confidence, id.clues.manufacturer, d.host.method)
        if (d.host.ports.isEmpty()) appendLine(csvRow(*head))
        for (p in d.host.ports) appendLine(csvRow(*head, p.protocol, p.port, p.state, p.service, p.banner))
    }
}

private fun report(devices: List<Device>): String = buildString {
    appendLine("IP Camera Recovery Pro")
    for (d in devices) {
        val id = d.identification
        appendLine("\n${d.ip}  ${d.name}  ${id.type} (${id.confidence})  ${id.clues.manufacturer}")
        if (d.openPorts.isEmpty()) appendLine("  No open ports")
        for (p in d.openPorts) appendLine("  ${p.protocol}/${p.port}  ${p.service}  ${p.banner}")
    }
}
