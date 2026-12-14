package com.ipcamerarecovery.pro.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Dvr
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ipcamerarecovery.pro.R
import com.ipcamerarecovery.pro.ResultFilter
import com.ipcamerarecovery.pro.core.*
import com.ipcamerarecovery.pro.ui.components.*

private const val SUMMARY_PORTS = 6

fun deviceIcon(type: DeviceType): ImageVector = when (type) {
    DeviceType.CAMERA -> Icons.Filled.Videocam
    DeviceType.NVR -> Icons.AutoMirrored.Filled.Dvr
    DeviceType.ROUTER -> Icons.Filled.Router
    DeviceType.MODEM -> Icons.Filled.SettingsInputAntenna
    DeviceType.COMPUTER -> Icons.Filled.Computer
    DeviceType.LAPTOP -> Icons.Filled.Laptop
    DeviceType.PHONE -> Icons.Filled.Smartphone
    DeviceType.PRINTER -> Icons.Filled.Print
    DeviceType.NAS -> Icons.Filled.Storage
    DeviceType.SWITCH -> Icons.Filled.Hub
    DeviceType.ACCESS_POINT -> Icons.Filled.Wifi
    DeviceType.IOT -> Icons.Filled.Sensors
    DeviceType.UNKNOWN -> Icons.Filled.Lan
}

fun typeName(type: DeviceType) = when (type) {
    DeviceType.CAMERA -> R.string.type_camera
    DeviceType.NVR -> R.string.type_nvr
    DeviceType.ROUTER -> R.string.type_router
    DeviceType.MODEM -> R.string.type_modem
    DeviceType.COMPUTER -> R.string.type_computer
    DeviceType.LAPTOP -> R.string.type_laptop
    DeviceType.PHONE -> R.string.type_phone
    DeviceType.PRINTER -> R.string.type_printer
    DeviceType.NAS -> R.string.type_nas
    DeviceType.SWITCH -> R.string.type_switch
    DeviceType.ACCESS_POINT -> R.string.type_ap
    DeviceType.IOT -> R.string.type_iot
    DeviceType.UNKNOWN -> R.string.type_unknown
}

fun confidenceName(confidence: Confidence) = when (confidence) {
    Confidence.HIGH -> R.string.confidence_high
    Confidence.MEDIUM -> R.string.confidence_medium
    Confidence.LOW -> R.string.confidence_low
    Confidence.UNKNOWN -> R.string.confidence_unknown
}

@Composable
fun reasonText(e: Evidence): String = stringResource(
    when (e.reason) {
        Reason.SELF -> R.string.reason_self
        Reason.ONVIF_CAMERA -> R.string.reason_onvif_camera
        Reason.ONVIF_RECORDER -> R.string.reason_onvif_recorder
        Reason.SADP -> R.string.reason_sadp
        Reason.UPNP -> R.string.reason_upnp
        Reason.MDNS -> R.string.reason_mdns
        Reason.WEB_PAGE -> R.string.reason_web
        Reason.RTSP_SERVICE -> R.string.reason_rtsp
        Reason.GATEWAY -> R.string.reason_gateway
        Reason.HOSTNAME -> R.string.reason_hostname
        Reason.PORT_HINT -> R.string.reason_port
        Reason.PORT_COMBINATION -> R.string.reason_combo
        Reason.SERVICE_BANNER -> R.string.reason_banner
    },
    e.detail,
)

/** Only open ports are listed here; everything else stays on the diagnostics view of the device page. */
@Composable
fun ScanResults(
    devices: List<Device>?, filter: ResultFilter, onOpen: (Device) -> Unit,
    state: LazyListState = rememberLazyListState(), header: @Composable () -> Unit = {},
) {
    val shown = devices?.view(filter.query, filter.type, filter.knownOnly, filter.sort).orEmpty()
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp).testTag("results"), state = state) {
        item { header() }
        if (devices != null && devices.isNotEmpty()) {
            item { FilterBar(devices, shown.size, filter) }
        }
        items(shown, key = { it.ip }) { device -> DeviceCard(device) { onOpen(device) } }
    }
}

@Composable
private fun FilterBar(devices: List<Device>, shown: Int, filter: ResultFilter) {
    Panel {
        Field(R.string.search_devices, filter.query, { filter.query = it }, modifier = Modifier.fillMaxWidth().testTag("search"))
        val types = listOf<DeviceType?>(null) +
            (devices.map { it.identification.type } + listOfNotNull(filter.type)).distinct().sortedBy { it.ordinal }
        Chips(types, filter.type, { stringResource(if (it == null) R.string.all_types else typeName(it)) }) { filter.type = it }
        Chips(DeviceSort.values().toList(), filter.sort, {
            stringResource(
                when (it) {
                    DeviceSort.IP -> R.string.sort_ip
                    DeviceSort.OPEN_PORTS -> R.string.sort_ports
                    DeviceSort.TYPE -> R.string.sort_type
                },
            )
        }) { filter.sort = it }
        Chips(listOf(false, true), filter.knownOnly, {
            stringResource(if (it) R.string.known_only else R.string.all_devices)
        }) { filter.knownOnly = it }
        Text(stringResource(R.string.shown_count, shown, devices.size), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun DeviceCard(device: Device, onClick: () -> Unit) {
    var expanded by remember(device.ip) { mutableStateOf(false) }
    val id = device.identification
    val open = device.openPorts
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("device-${device.ip}")) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(deviceIcon(id.type), contentDescription = stringResource(typeName(id.type)))
                Column(Modifier.weight(1f)) {
                    Text(device.ip, style = MaterialTheme.typography.titleMedium)
                    val label = listOf(device.name, id.clues.manufacturer).filter { it.isNotEmpty() }.distinct().joinToString(" · ")
                    if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(typeName(id.type)) + " · " + stringResource(confidenceName(id.confidence)),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        stringResource(R.string.status_online) + " · " +
                            if (open.isEmpty()) stringResource(R.string.no_open_ports)
                            else stringResource(R.string.open_count, open.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                IconButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("expand-${device.ip}")) {
                    Icon(
                        if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = stringResource(R.string.show_more),
                    )
                }
            }
            if (!expanded && open.isNotEmpty()) {
                Text(
                    open.take(SUMMARY_PORTS).joinToString("  •  ") { "${it.port} ${it.service}" } +
                        if (open.size > SUMMARY_PORTS) "  +${open.size - SUMMARY_PORTS}" else "",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (expanded) {
                for (p in open) Text("${p.protocol}/${p.port}  ${p.service}  ${p.banner}", style = MaterialTheme.typography.bodySmall)
                for (e in id.clues.evidence.filter { it.type == id.type }.distinctBy { it.reason }) {
                    Text(reasonText(e), style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = onClick) { Text(stringResource(R.string.details)) }
            }
        }
    }
}
