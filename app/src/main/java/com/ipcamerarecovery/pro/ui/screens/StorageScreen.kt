package com.ipcamerarecovery.pro.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ipcamerarecovery.pro.AppViewModel
import com.ipcamerarecovery.pro.R
import com.ipcamerarecovery.pro.core.StorageCalculator
import com.ipcamerarecovery.pro.ui.components.*
import java.util.Locale

private fun number(v: Double) = String.format(Locale.US, "%.1f", v)

@Composable
fun StorageScreen(model: AppViewModel, isArabic: Boolean) {
    var disks by remember { mutableStateOf("1") }
    var size by remember { mutableStateOf("4") }
    var raid by remember { mutableStateOf("none") }
    var reserved by remember { mutableStateOf("0") }
    var target by remember { mutableStateOf(30) }
    val groups = model.cameraGroups

    val result = runCatching {
        StorageCalculator.calculate(groups.toList(), disks.toInt(), size.toDouble(), raid, reserved.ifEmpty { "0" }.toInt(), target)
    }.getOrNull()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
        Text(stringResource(R.string.storage_title), style = MaterialTheme.typography.titleLarge)
        groups.forEachIndexed { i, g ->
            key(i, groups.size) {
                var count by remember { mutableStateOf(g.count.toString()) }
                var fps by remember { mutableStateOf(g.fps.toString()) }
                var bitrate by remember { mutableStateOf(if (g.bitrate > 0) g.bitrate.toString() else "") }
                var percent by remember { mutableStateOf(g.recordingPercent.toString()) }
                Panel {
                    // unparsable input becomes 0, which the calculator rejects visibly
                    Field(R.string.count, count, { count = it; groups[i] = groups[i].copy(count = it.toIntOrNull() ?: 0) }, number = true)
                    Text(stringResource(R.string.resolution))
                    Chips(StorageCalculator.RESOLUTIONS.keys.toList(), g.resolution, { it }) { groups[i] = groups[i].copy(resolution = it) }
                    Text(stringResource(R.string.codec))
                    Chips(StorageCalculator.CODECS.keys.toList(), g.codec, { it }) { groups[i] = groups[i].copy(codec = it) }
                    Field(R.string.fps, fps, { fps = it; groups[i] = groups[i].copy(fps = it.toIntOrNull() ?: 0) }, number = true)
                    Field(R.string.bitrate, bitrate, { bitrate = it; groups[i] = groups[i].copy(bitrate = if (it.isEmpty()) 0.0 else it.toDoubleOrNull() ?: -1.0) }, number = true)
                    Field(R.string.recording, percent, { percent = it; groups[i] = groups[i].copy(recordingPercent = it.toIntOrNull() ?: 0) }, number = true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = g.audio, onCheckedChange = { groups[i] = groups[i].copy(audio = it) })
                        Text(stringResource(R.string.audio))
                    }
                    if (groups.size > 1) TextButton(onClick = { groups.removeAt(i) }) { Text(stringResource(R.string.remove)) }
                }
            }
        }
        OutlinedButton(onClick = { groups.add(groups.last()) }) { Text(stringResource(R.string.add_group)) }
        Panel {
            Field(R.string.disks, disks, { disks = it }, number = true)
            Field(R.string.size, size, { size = it }, number = true)
            Chips(listOf("0.5", "1", "2", "4", "6", "8", "10", "12", "16", "20"), size, { "$it TB" }) { size = it }
            Text(stringResource(R.string.raid))
            Chips(StorageCalculator.RAID, raid, { it }) { raid = it }
            Field(R.string.reserved, reserved, { reserved = it }, number = true)
            Text(stringResource(R.string.target))
            Chips(listOf(7, 15, 30, 60, 90), target, { it.toString() }) { target = it }
        }
        if (result == null) {
            Text(stringResource(R.string.invalid), color = MaterialTheme.colorScheme.error)
        } else {
            val rows = listOf(
                R.string.days to number(result.days),
                R.string.range to "${number(result.minDays)} – ${number(result.maxDays)}",
                R.string.count to result.cameras.toString(),
                R.string.total_mbps to number(result.totalMbps),
                R.string.daily to number(result.dailyGb),
                R.string.weekly to number(result.dailyGb * 7),
                R.string.monthly to number(result.dailyGb * 30),
                R.string.usable to number(result.usableGb),
                R.string.needed to number(result.neededNominalTb),
                R.string.utilization to number(result.utilizationPercent),
            ).map { stringResource(it.first) to it.second }
            Panel {
                for ((label, value) in rows) SpecItemRow(label, value, isMono = true)
                Text(stringResource(R.string.estimate), style = MaterialTheme.typography.bodySmall)
            }
            ExportButtons("storage", { rows.joinToString("\n") { csvRow(it.first, it.second) } },
                { "IP Camera Recovery Pro\n\n" + rows.joinToString("\n") { "${it.first}: ${it.second}" } })
        }
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.lens), style = MaterialTheme.typography.titleMedium)
        LensCard(isArabic)
        Spacer(Modifier.height(16.dp))
    }
}
