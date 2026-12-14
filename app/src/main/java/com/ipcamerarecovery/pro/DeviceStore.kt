package com.ipcamerarecovery.pro

import android.content.Context
import com.ipcamerarecovery.pro.core.Device
import org.json.JSONObject
import java.io.File

/** First and last time each address was seen on a network. Separate from the scan history file. */
class DeviceStore(context: Context) {
    private val file = File(context.filesDir, "devices.json")

    private fun load(): JSONObject = try {
        JSONObject(file.readText())
    } catch (e: Exception) {
        JSONObject()
    }

    fun firstSeen(network: String): Map<String, Long> {
        val all = load()
        return all.keys().asSequence().filter { it.startsWith("$network|") }
            .associate { it.substringAfter('|') to all.getJSONObject(it).optLong("first") }
    }

    fun record(network: String, devices: List<Device>) {
        val all = load()
        for (d in devices) {
            all.put("$network|${d.ip}", JSONObject().put("first", d.firstSeen).put("last", d.lastSeen))
        }
        val keys = all.keys().asSequence().toList()
        if (keys.size > 2000) {
            keys.sortedBy { all.getJSONObject(it).optLong("last") }.take(keys.size - 2000).forEach { all.remove(it) }
        }
        runCatching { file.writeText(all.toString()) }
    }
}
