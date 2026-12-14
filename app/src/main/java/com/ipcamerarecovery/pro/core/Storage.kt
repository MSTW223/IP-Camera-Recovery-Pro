package com.ipcamerarecovery.pro.core

import kotlin.math.pow

data class CameraGroup(
    val count: Int = 4, val resolution: String = "4MP", val codec: String = "H.265", val fps: Int = 20,
    /** Mbit/s entered by the user; 0 means use the planning estimate. */
    val bitrate: Double = 0.0, val recordingPercent: Int = 100, val audio: Boolean = false,
)

data class StorageResult(
    val cameras: Int, val totalMbps: Double, val dailyGb: Double, val usableGb: Double,
    val days: Double, val minDays: Double, val maxDays: Double,
    val neededNominalTb: Double, val utilizationPercent: Double,
)

/** Decimal units: 1 TB = 1000 GB, 1 Mbps = 1,000,000 bit/s. */
object StorageCalculator {
    /** H.264 at 25 fps, medium scene. Planning values, not measurements. */
    val RESOLUTIONS = linkedMapOf(
        "CIF" to 0.5, "D1" to 1.5, "720p" to 3.0, "1080p" to 5.0, "2MP" to 5.0, "3MP" to 7.0, "4MP" to 8.0,
        "5MP" to 10.0, "6MP" to 12.0, "8MP" to 16.0, "12MP" to 22.0,
    )
    val CODECS = linkedMapOf("H.264" to 1.0, "H.264+" to 0.7, "H.265" to 0.6, "H.265+" to 0.45, "MJPEG" to 5.0)
    val RAID = listOf("none", "JBOD", "RAID0", "RAID1", "RAID5", "RAID6", "RAID10")

    fun estimateMbps(resolution: String, codec: String, fps: Int): Double {
        val base = requireNotNull(RESOLUTIONS[resolution]) { "unknown resolution" }
        val factor = requireNotNull(CODECS[codec]) { "unknown codec" }
        require(fps in 1..120) { "FPS must be 1-120" }
        return base * factor * (fps / 25.0).pow(0.6)
    }

    fun usableGb(disks: Int, sizeTb: Double, raid: String, reservedPercent: Int = 0): Double {
        require(disks >= 1 && sizeTb > 0 && reservedPercent in 0..99) { "invalid disk configuration" }
        val minimum = mapOf("RAID0" to 2, "RAID1" to 2, "RAID5" to 3, "RAID6" to 4, "RAID10" to 4)[raid] ?: 1
        require(disks >= minimum && (raid != "RAID10" || disks % 2 == 0)) { "invalid disk count for $raid" }
        val data = when (raid) {
            "RAID1" -> 1
            "RAID5" -> disks - 1
            "RAID6" -> disks - 2
            "RAID10" -> disks / 2
            else -> disks
        }
        return data * sizeTb * 1000 * (100 - reservedPercent) / 100
    }

    fun calculate(
        groups: List<CameraGroup>, disks: Int, sizeTb: Double, raid: String = "none",
        reservedPercent: Int = 0, targetDays: Int = 30,
    ): StorageResult {
        require(groups.isNotEmpty()) { "add at least one camera" }
        val usable = usableGb(disks, sizeTb, raid, reservedPercent)
        var count = 0
        var mbps = 0.0
        var low = 0.0
        var mid = 0.0
        var high = 0.0
        for (g in groups) {
            require(g.count >= 1 && g.bitrate >= 0 && g.recordingPercent in 1..100) { "invalid camera settings" }
            val video = if (g.bitrate > 0) g.bitrate else estimateMbps(g.resolution, g.codec, g.fps)
            val audio = if (g.audio) 0.064 else 0.0
            val gbPerMbps = 86400.0 / 8 / 1000 * g.recordingPercent / 100 * g.count
            val spread = if (g.bitrate > 0) 1.0 to 1.0 else 0.6 to 1.5
            low += (video * spread.first + audio) * gbPerMbps
            mid += (video + audio) * gbPerMbps
            high += (video * spread.second + audio) * gbPerMbps
            mbps += (video + audio) * g.count
            count += g.count
        }
        val need = mid * targetDays
        // a higher bitrate gives fewer days
        return StorageResult(count, mbps, mid, usable, usable / mid, usable / high, usable / low,
            need / (usable / (disks * sizeTb)), need / usable * 100)
    }
}
