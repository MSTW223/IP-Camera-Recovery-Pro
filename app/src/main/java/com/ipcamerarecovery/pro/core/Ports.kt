package com.ipcamerarecovery.pro.core

enum class ScanMode { DISCOVERY, CAMERA, TOP100, CUSTOM, FULL, UDP }

object Ports {
    val CAMERA = listOf(80, 443, 554, 8000, 37777, 8080, 8899)
    val TOP100 = ("7 9 13 21 22 23 25 26 37 53 79 80 81 88 106 110 111 113 119 135 139 143 144 179 199 389 427 " +
        "443 444 445 465 513 514 515 543 544 548 554 587 631 646 873 990 993 995 1025 1026 1027 1028 1029 1110 " +
        "1433 1720 1723 1755 1900 2000 2001 2049 2121 2717 3000 3128 3306 3389 3986 4899 5000 5009 5051 5060 " +
        "5101 5190 5357 5432 5631 5666 5800 5900 6000 6001 6646 7070 8000 8008 8009 8080 8081 8443 8888 9100 " +
        "9999 10000 32768 49152 49153 49154 49155 49156 49157").split(" ").map { it.toInt() }
    val UDP = listOf(53, 67, 69, 123, 137, 161, 500, 514, 520, 1900, 3702, 4500, 5060, 5353)

    fun parse(text: String): List<Int> {
        val out = sortedSetOf<Int>()
        for (part in text.replace('–', '-').split(",").map { it.trim() }.filter { it.isNotEmpty() }) {
            val a = part.substringBefore('-').trim().toIntOrNull()
            val b = part.substringAfter('-').trim().toIntOrNull()
            require(a != null && b != null && a in 1..65535 && b in a..65535) { "invalid port range: $part" }
            out.addAll(a..b)
        }
        require(out.isNotEmpty()) { "no ports given" }
        return out.toList()
    }

    fun forMode(mode: ScanMode, custom: String): List<Int> = when (mode) {
        ScanMode.DISCOVERY -> emptyList()
        ScanMode.CAMERA -> CAMERA
        ScanMode.TOP100 -> TOP100
        ScanMode.CUSTOM -> parse(custom)
        ScanMode.FULL -> (1..65535).toList()
        ScanMode.UDP -> if (custom.isBlank()) UDP else parse(custom)
    }
}
