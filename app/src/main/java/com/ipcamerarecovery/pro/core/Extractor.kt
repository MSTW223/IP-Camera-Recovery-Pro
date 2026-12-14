package com.ipcamerarecovery.pro.core

import java.net.URI

data class StreamRow(
    val channel: Int, val profile: String, val token: String, val type: String, val resolution: String,
    val encoding: String, val url: String, val source: String, val ptz: Boolean, val validation: Validation,
)

data class Extraction(
    val status: String, val information: Map<String, String>, val deviceType: String,
    val streams: List<StreamRow>, val log: List<String>, val onvifPort: Int,
)

object Extractor {
    const val SOURCE_ONVIF = "Discovered via ONVIF"
    const val SOURCE_TEMPLATE = "Suggested template"

    private val TEMPLATES = listOf(
        "Hikvision" to listOf("Streaming/Channels/101" to "Main", "Streaming/Channels/102" to "Sub"),
        "Dahua" to listOf("cam/realmonitor?channel=1&subtype=0" to "Main", "cam/realmonitor?channel=1&subtype=1" to "Sub"),
        "Axis" to listOf("axis-media/media.amp" to "Main"),
    )

    fun extract(host: String, httpPort: Int, user: String, password: String): Extraction {
        val log = mutableListOf<String>()
        var client: OnvifClient? = null
        var usedPort = httpPort
        for (candidate in listOf(httpPort, 8000, 8899, 2020).distinct()) {
            try {
                client = OnvifClient(host, candidate, user, password).connect()
                usedPort = candidate
                break
            } catch (e: OnvifException) {
                log.add("ONVIF port $candidate: ${e.status}")
                if (e.status == "Unauthorized") return failed("Unauthorized", log, candidate)
            }
        }
        val onvif = client ?: return templates(host, user, password, log, httpPort)
        return try {
            val info = onvif.information()
            val (media2, profiles) = onvif.profiles()
            val channels = profiles.groupBy { it.source.ifEmpty { it.token } }.values.toList()
            val rows = mutableListOf<StreamRow>()
            channels.forEachIndexed { index, group ->
                val ranked = group.sortedByDescending { it.width * it.height }
                for (p in group) {
                    val url = try {
                        onvif.streamUri(p.token, media2)
                    } catch (e: OnvifException) {
                        log.add("${p.name}: ${e.message}")
                        continue
                    }
                    // Main/Sub is inferred from resolution within each video source
                    val type = when (ranked.indexOf(p)) { 0 -> "Main"; 1 -> "Sub"; else -> "Additional" }
                    rows.add(StreamRow(index + 1, p.name, p.token, type,
                        if (p.width > 0) "${p.width}×${p.height}" else "", p.encoding, url, SOURCE_ONVIF, p.ptz,
                        Rtsp.validate(url, user, password)))
                }
            }
            val scopes = try { onvif.scopes() } catch (e: OnvifException) { "" }
            val recorder = scopes.contains("storage", true) || info["Model"].orEmpty().contains("NVR", true)
            val kind = when {
                recorder -> "NVR/DVR"
                channels.size > 1 -> "Multi-channel device"
                else -> "IP Camera"
            }
            Extraction(if (user.isEmpty()) "Connected" else "Authentication Success", info, kind,
                rows.sortedWith(compareBy({ it.channel }, { it.type != "Main" })), log, usedPort)
        } catch (e: OnvifException) {
            log.add(e.message.orEmpty())
            failed(e.status, log, usedPort)
        }
    }

    private fun failed(status: String, log: List<String>, port: Int) =
        Extraction(status, emptyMap(), "Unknown", emptyList(), log, port)

    /** Without ONVIF, try documented vendor paths and keep only those that answer DESCRIBE. */
    private fun templates(host: String, user: String, password: String, log: MutableList<String>, port: Int): Extraction {
        for ((vendor, paths) in TEMPLATES) {
            val rows = mutableListOf<StreamRow>()
            for ((path, type) in paths) {
                val url = "rtsp://${URI("http://$host").host}:554/$path"
                val v = Rtsp.validate(url, user, password)
                if (v.connect != "PASS") return failed("ONVIF Not Supported", log, port)
                // stop at the first rejection so the account is not locked out
                if (v.auth.startsWith("FAIL")) return failed("Unauthorized", log, port)
                if (v.describe == "PASS") {
                    rows.add(StreamRow(1, vendor, "", type, "", "", url, SOURCE_TEMPLATE, false, v))
                }
            }
            if (rows.isNotEmpty()) {
                return Extraction("ONVIF Not Supported", mapOf("Manufacturer" to "$vendor (path match only)"),
                    "Unknown", rows, log, port)
            }
        }
        return failed("ONVIF Not Supported", log, port)
    }
}
