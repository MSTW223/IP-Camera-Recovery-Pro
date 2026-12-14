package com.ipcamerarecovery.pro.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ipcamerarecovery.pro.R
import com.ipcamerarecovery.pro.core.Ports
import com.ipcamerarecovery.pro.core.Scanner
import com.ipcamerarecovery.pro.core.Scope
import com.ipcamerarecovery.pro.ui.components.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class Report(val replies: List<Long>, val ports: List<String>)

@Composable
fun DiagnosticsScreen() {
    var host by remember { mutableStateOf("") }
    var report by remember { mutableStateOf<Report?>(null) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf("192.168.1.10") }
    var prefix by remember { mutableStateOf("24") }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
        Panel {
            Field(R.string.host, host, { host = it })
            Button(enabled = !busy && host.isNotBlank(), onClick = {
                busy = true
                error = ""
                report = null
                scope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            val ip = Scope.resolve(host)
                            Report((1..4).mapNotNull { Scanner.ping(ip) },
                                Ports.CAMERA.map { port -> Scanner.tcp(ip, port).let { "$port: ${it.first} (${it.second} ms)" } })
                        }
                    }.onSuccess { report = it }.onFailure { error = it.message.orEmpty() }
                    busy = false
                }
            }) { Text(stringResource(if (busy) R.string.working else R.string.run)) }
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        }
        report?.let { r ->
            Panel {
                Text(stringResource(R.string.ping))
                SpecItemRow(stringResource(R.string.received), "${r.replies.size} / 4")
                if (r.replies.isNotEmpty()) SpecItemRow(stringResource(R.string.latency), r.replies.average().toLong().toString())
                Text(stringResource(R.string.camera_ports))
                for (line in r.ports) Text(line)
            }
        }
        Panel {
            Text(stringResource(R.string.subnet), style = MaterialTheme.typography.titleMedium)
            Field(R.string.host, address, { address = it })
            Field(R.string.prefix, prefix, { prefix = it }, number = true)
            val info = runCatching {
                val bits = prefix.toInt().also { require(it in 1..30) }
                val mask = (0xFFFFFFFFL shl (32 - bits)) and 0xFFFFFFFFL
                val network = Scope.toLong(address) and mask
                val broadcast = network or (mask xor 0xFFFFFFFFL)
                fun text(v: Long) = "${v shr 24 and 255}.${v shr 16 and 255}.${v shr 8 and 255}.${v and 255}"
                listOf("Netmask" to text(mask), "Network" to text(network), "Broadcast" to text(broadcast),
                    "Hosts" to "${text(network + 1)} – ${text(broadcast - 1)}", "Count" to (broadcast - network - 1).toString())
            }.getOrNull()
            if (info == null) Text(stringResource(R.string.invalid)) else for ((k, v) in info) SpecItemRow(k, v, isMono = true)
        }
    }
}
