package com.ipcamerarecovery.pro.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.PlayerView
import com.ipcamerarecovery.pro.AppViewModel
import com.ipcamerarecovery.pro.R
import com.ipcamerarecovery.pro.core.Preset
import com.ipcamerarecovery.pro.core.Rtsp
import com.ipcamerarecovery.pro.core.StreamRow
import com.ipcamerarecovery.pro.ui.components.*

@Composable
fun CameraScreen(model: AppViewModel) {
    var playing by remember { mutableStateOf<StreamRow?>(null) }
    val result = model.extraction
    val context = LocalContext.current

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
        Panel {
            Field(R.string.host, model.host, { model.host = it })
            Field(R.string.http_port, model.httpPort, { model.httpPort = it }, number = true)
            Field(R.string.username, model.user, { model.user = it })
            Field(R.string.password, model.password, { model.password = it }, secret = true)
            Button(
                onClick = {
                    playing = null
                    model.extract()
                },
                enabled = !model.extracting && model.host.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(if (model.extracting) R.string.working else R.string.extract)) }
            if (model.cameraError.isNotEmpty()) Text(model.cameraError, color = MaterialTheme.colorScheme.error)
        }
        if (result == null) return@Column

        Panel {
            Text("${result.status} · ${result.deviceType}", style = MaterialTheme.typography.titleMedium)
            for ((key, value) in model.information) if (value.isNotEmpty()) Text("$key: $value")
            for (line in result.log) Text(line, style = MaterialTheme.typography.bodySmall)
        }
        playing?.let { row ->
            key(row.url) { RtspPlayer(row.url, model.user, model.password) { playing = null } }
        }
        for (row in result.streams) {
            Panel {
                Text("${stringResource(R.string.channel)} ${row.channel} · ${row.type} · ${row.profile}", style = MaterialTheme.typography.titleSmall)
                Text("${row.resolution} ${row.encoding}")
                Text(Rtsp.masked(row.url, model.user))
                Text(row.source + if (row.source != "Discovered via ONVIF") " (DESCRIBE verified)" else "", style = MaterialTheme.typography.bodySmall)
                for ((stage, state) in row.validation.stages()) Text("$stage: $state", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("RTSP", row.url)) // without credentials
                    }) { Text(stringResource(R.string.copy)) }
                    Button(onClick = { playing = row }) { Text(stringResource(R.string.play)) }
                }
                if (row.ptz) PtzControls(model, row.token)
            }
        }
        Text(stringResource(R.string.inferred), style = MaterialTheme.typography.bodySmall)
        if (result.streams.isNotEmpty()) {
            fun values(r: StreamRow) = arrayOf(r.channel, r.profile, r.type, r.resolution, r.encoding,
                Rtsp.masked(r.url, model.user), r.source, r.validation.stages().joinToString("; ") { "${it.first}: ${it.second}" })
            ExportButtons(
                "rtsp",
                { csvRow("channel", "profile", "type", "resolution", "codec", "url", "source", "validation") + "\n" +
                    result.streams.joinToString("\n") { csvRow(*values(it)) } },
                { "IP Camera Recovery Pro\n\n" + result.streams.joinToString("\n\n") { values(it).joinToString("\n") } },
            )
        }
    }
}

@Composable
private fun PtzControls(model: AppViewModel, profile: String) {
    var error by remember { mutableStateOf("") }
    var presets by remember { mutableStateOf<List<Preset>>(emptyList()) }
    fun move(x: Float, y: Float, zoom: Float) = model.ptz({ error = it }) {
        it.move(profile, x, y, zoom)
        Thread.sleep(400) // one short step per press
        it.stop(profile)
    }
    Text("PTZ")
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((label, v) in listOf("←" to Triple(-.5f, 0f, 0f), "↑" to Triple(0f, .5f, 0f), "↓" to Triple(0f, -.5f, 0f),
            "→" to Triple(.5f, 0f, 0f), "+" to Triple(0f, 0f, .5f), "−" to Triple(0f, 0f, -.5f))) {
            TextButton(onClick = { move(v.first, v.second, v.third) }, contentPadding = PaddingValues(4.dp), modifier = Modifier.weight(1f)) { Text(label) }
        }
    }
    TextButton(onClick = { model.ptz({ error = it }) { presets = it.presets(profile) } }) { Text(stringResource(R.string.presets)) }
    for (preset in presets) {
        TextButton(onClick = { model.ptz({ error = it }) { it.gotoPreset(profile, preset.token) } }) { Text(preset.name.ifEmpty { preset.token }) }
    }
    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
}

/** Plays inside the app. "Playback PASS" means a video frame was actually drawn. */
@OptIn(UnstableApi::class)
@Composable
private fun RtspPlayer(url: String, user: String, password: String, onClose: () -> Unit) {
    val context = LocalContext.current
    var state by remember { mutableStateOf("…") }
    val player = remember {
        // the media library must not log URLs that carry credentials
        androidx.media3.common.util.Log.setLogLevel(androidx.media3.common.util.Log.LOG_LEVEL_OFF)
        ExoPlayer.Builder(context).build().apply {
            addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    state = "PASS"
                }

                override fun onPlayerError(error: PlaybackException) {
                    state = "FAIL (${error.errorCodeName})"
                }
            })
            val item = MediaItem.fromUri(Uri.parse(Rtsp.withCredentials(url, user, password)))
            setMediaSource(RtspMediaSource.Factory().setForceUseRtpTcp(true).createMediaSource(item))
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    Panel {
        AndroidView(
            factory = { PlayerView(it).apply { this.player = player } },
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
        )
        Text("${stringResource(R.string.playback)}: $state")
        TextButton(onClick = onClose) { Text(stringResource(R.string.stop)) }
    }
}
