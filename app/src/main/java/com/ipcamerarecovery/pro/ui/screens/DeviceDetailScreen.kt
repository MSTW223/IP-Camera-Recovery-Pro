package com.ipcamerarecovery.pro.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ipcamerarecovery.pro.R
import com.ipcamerarecovery.pro.core.Device
import com.ipcamerarecovery.pro.ui.components.Panel
import java.text.DateFormat
import java.util.Date

@Composable
private fun Title(text: Int) = Text(stringResource(text), style = MaterialTheme.typography.titleMedium)

/** A value that could not be established is shown as such, never filled in. */
@Composable
private fun Info(label: Int, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(label), Modifier.weight(0.4f), style = MaterialTheme.typography.bodySmall)
        Text(
            value.ifEmpty { stringResource(R.string.not_available) }, Modifier.weight(0.6f),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
fun DeviceDetailScreen(device: Device, onBack: () -> Unit, onOpenCamera: (String) -> Unit) {
    var diagnostics by remember(device.ip) { mutableStateOf(false) }
    val id = device.identification
    val time = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    BackHandler(onBack = onBack)

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp).testTag("details")) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                }
                Icon(deviceIcon(id.type), contentDescription = null)
                Text("  ${device.ip}", style = MaterialTheme.typography.titleLarge)
            }
        }
        item {
            Panel {
                Title(R.string.network_info)
                Info(R.string.info_ip, device.ip)
                Info(R.string.info_ipv4, device.ip)
                Info(R.string.info_hostname, device.host.hostname)
                Info(R.string.info_name, id.clues.name)
                Info(R.string.info_mac, id.clues.mac)
                Info(R.string.info_vendor, id.clues.manufacturer)
                Info(R.string.info_model, id.clues.model)
                Info(R.string.info_type, stringResource(typeName(id.type)))
                Info(R.string.info_os, id.clues.os)
                Info(R.string.info_subnet, device.subnet)
                Info(R.string.info_gateway, device.gateway)
                Info(R.string.info_latency, device.host.responseMs?.let { "$it ms" }.orEmpty())
                Info(R.string.info_first_seen, time.format(Date(device.firstSeen)))
                Info(R.string.info_last_seen, time.format(Date(device.lastSeen)))
                Info(R.string.info_status, stringResource(R.string.status_online) + " (${device.host.method})")
            }
        }
        item {
            Panel {
                Title(R.string.identification)
                Info(R.string.info_type, stringResource(typeName(id.type)))
                Info(R.string.info_confidence, stringResource(confidenceName(id.confidence)))
                Text(stringResource(R.string.evidence), style = MaterialTheme.typography.bodySmall)
                if (id.clues.evidence.isEmpty()) Text(stringResource(R.string.reason_none))
                for (e in id.clues.evidence) Text("• " + reasonText(e), style = MaterialTheme.typography.bodySmall)
                Info(R.string.info_identified, time.format(Date(device.lastSeen)))
                Text(stringResource(R.string.mac_note), style = MaterialTheme.typography.bodySmall)
            }
        }
        item {
            Panel {
                Title(R.string.port_info)
                if (device.openPorts.isEmpty()) Text(stringResource(R.string.no_open_ports))
                for (p in device.openPorts) {
                    Text("${p.port}/${p.protocol.uppercase()}  ${p.service}  ${p.state}", style = MaterialTheme.typography.bodyMedium)
                    if (p.banner.isNotEmpty()) Text(p.banner, style = MaterialTheme.typography.bodySmall)
                }
                val others = device.host.ports.filter { it.state != "OPEN" }
                if (others.isNotEmpty()) {
                    TextButton(onClick = { diagnostics = !diagnostics }, modifier = Modifier.testTag("diagnostics")) {
                        Text(stringResource(if (diagnostics) R.string.hide_diagnostics else R.string.show_diagnostics, others.size))
                    }
                    if (diagnostics) {
                        for (p in others) Text("${p.port}/${p.protocol.uppercase()}  ${p.state}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                TextButton(onClick = { onOpenCamera(device.ip) }) { Text(stringResource(R.string.open_camera)) }
            }
        }
    }
}
