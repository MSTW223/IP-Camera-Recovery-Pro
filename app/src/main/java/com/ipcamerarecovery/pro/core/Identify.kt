package com.ipcamerarecovery.pro.core

enum class DeviceType {
    CAMERA, NVR, ROUTER, MODEM, COMPUTER, LAPTOP, PHONE, PRINTER, NAS, SWITCH, ACCESS_POINT, IOT, UNKNOWN
}

enum class Confidence { HIGH, MEDIUM, LOW, UNKNOWN }

/** Evidence from one source never adds up with itself, so many ports cannot outvote a declaration. */
enum class Source { SELF, ONVIF, SADP, UPNP, MDNS, HTTP, RTSP, GATEWAY, NAME, BANNER, PORTS }

enum class Reason {
    SELF, ONVIF_CAMERA, ONVIF_RECORDER, SADP, UPNP, MDNS, WEB_PAGE, RTSP_SERVICE, GATEWAY, HOSTNAME,
    PORT_HINT, PORT_COMBINATION, SERVICE_BANNER,
}

data class Evidence(val source: Source, val reason: Reason, val detail: String, val type: DeviceType?, val weight: Int)

/** Everything a device said about itself. Empty fields stay empty; nothing is guessed. */
data class Clues(
    val evidence: List<Evidence> = emptyList(), val manufacturer: String = "", val model: String = "",
    val name: String = "", val mac: String = "", val os: String = "",
) {
    operator fun plus(other: Clues) = Clues(
        (evidence + other.evidence).distinct(), manufacturer.ifEmpty { other.manufacturer },
        model.ifEmpty { other.model }, name.ifEmpty { other.name }, mac.ifEmpty { other.mac }, os.ifEmpty { other.os },
    )
}

data class Identification(
    val type: DeviceType, val confidence: Confidence, val score: Int, val clues: Clues,
)

object Identify {
    private class Signature(pattern: String, val type: DeviceType, val weight: Int) {
        val regex = Regex(pattern, RegexOption.IGNORE_CASE)
    }

    // matched against what the device itself publishes: web title, Server header, auth realm, UPnP strings
    private val SIGNATURES = listOf(
        Signature("routeros|mikrotik", DeviceType.ROUTER, 75),
        Signature("\\b(modem|a?dsl|vdsl|gpon|ont)\\b", DeviceType.MODEM, 65),
        Signature("\\brouter\\b|openwrt|\\bluci\\b|dd-wrt|\\barcher\\b|fritz!?box|asuswrt", DeviceType.ROUTER, 65),
        Signature("access point|unifi ap|\\beap\\d{3}", DeviceType.ACCESS_POINT, 65),
        Signature("(managed|smart|ethernet|gigabit|poe) switch|procurve", DeviceType.SWITCH, 60),
        Signature("synology|diskstation|\\bqnap\\b|truenas|freenas|openmediavault|my ?cloud", DeviceType.NAS, 75),
        Signature("laserjet|officejet|deskjet|\\bprinter\\b|lexmark|kyocera", DeviceType.PRINTER, 65),
        Signature("network video recorder|\\b[nd]vr\\b", DeviceType.NVR, 65),
        Signature("ip ?cam(era)?\\b|network camera|app-webs|dnvrs-webs|hikvision|dahua|\\baxis\\b|reolink|uniview|amcrest|foscam", DeviceType.CAMERA, 55),
        Signature("microsoft-iis|microsoft-httpapi|openssh_for_windows", DeviceType.COMPUTER, 45),
        Signature("esp8266|esp32|tasmota|\\bshelly\\b|home assistant|philips hue", DeviceType.IOT, 60),
    )

    private val VENDORS = listOf(
        "Hikvision" to "hikvision|app-webs|dnvrs-webs", "Dahua" to "\\bdahua\\b", "Axis" to "\\baxis\\b",
        "Reolink" to "reolink", "Uniview" to "uniview", "TP-Link" to "tp-?link", "MikroTik" to "mikrotik|routeros",
        "Synology" to "synology|diskstation", "QNAP" to "\\bqnap\\b", "HP" to "\\bhp\\b|hewlett|laserjet|officejet|deskjet",
        "Brother" to "\\bbrother\\b", "Epson" to "\\bepson\\b", "Canon" to "\\bcanon\\b", "Ubiquiti" to "ubiquiti|unifi",
        "Netgear" to "netgear", "ASUS" to "\\basus", "Huawei" to "huawei", "ZTE" to "\\bzte\\b",
        "D-Link" to "d-link", "Linksys" to "linksys", "Zyxel" to "zyxel",
    ).map { it.first to Regex(it.second, RegexOption.IGNORE_CASE) }

    fun vendor(text: String) = VENDORS.firstOrNull { it.second.containsMatchIn(text) }?.first.orEmpty()

    private fun signatures(text: String, source: Source, reason: Reason): List<Evidence> =
        SIGNATURES.mapNotNull { s ->
            s.regex.find(text)?.let { Evidence(source, reason, it.value, s.type, s.weight) }
        }

    fun self(ip: String) = Clues(listOf(Evidence(Source.SELF, Reason.SELF, ip, DeviceType.PHONE, 100)))

    fun gateway(ip: String) = Clues(listOf(Evidence(Source.GATEWAY, Reason.GATEWAY, ip, DeviceType.ROUTER, 60)))

    fun onvif(types: String, scopes: String, name: String): Clues {
        val recorder = types.contains("NetworkVideoStorage", true) ||
            Regex("/type/(NetworkVideoRecorder|NetworkVideoStorage|NVR)", RegexOption.IGNORE_CASE).containsMatchIn(scopes)
        val evidence = if (recorder) Evidence(Source.ONVIF, Reason.ONVIF_RECORDER, name, DeviceType.NVR, 90)
        else Evidence(Source.ONVIF, Reason.ONVIF_CAMERA, name, DeviceType.CAMERA, 85)
        val model = Regex("/hardware/(\\S+)").find(scopes)?.groupValues?.get(1).orEmpty()
        return Clues(listOf(evidence), vendor("$scopes $name"), model, name)
    }

    fun sadp(model: String, mac: String): Clues {
        val type = when {
            Regex("^(i?DS-[789]\\d|.*(NVR|DVR))", RegexOption.IGNORE_CASE).containsMatchIn(model) -> DeviceType.NVR to 90
            Regex("^(i?DS-2|.*IPC)", RegexOption.IGNORE_CASE).containsMatchIn(model) -> DeviceType.CAMERA to 90
            else -> DeviceType.CAMERA to 50
        }
        return Clues(listOf(Evidence(Source.SADP, Reason.SADP, model, type.first, type.second)), "Hikvision", model, mac = mac)
    }

    fun upnp(deviceTypes: List<String>, friendlyName: String, manufacturer: String, model: String): Clues {
        fun declared(kind: String, type: DeviceType, weight: Int) =
            deviceTypes.firstOrNull { ":device:$kind" in it }?.let { Evidence(Source.UPNP, Reason.UPNP, kind, type, weight) }
        val evidence = listOfNotNull(
            declared("InternetGatewayDevice", DeviceType.ROUTER, 85),
            declared("WLANAccessPointDevice", DeviceType.ACCESS_POINT, 70),
            declared("Printer", DeviceType.PRINTER, 85),
            declared("DigitalSecurityCamera", DeviceType.CAMERA, 85),
            declared("MediaRenderer", DeviceType.IOT, 55),
        )
        val text = "$friendlyName $manufacturer $model"
        return Clues(
            evidence + signatures(text, Source.UPNP, Reason.UPNP),
            manufacturer.ifEmpty { vendor(text) }, model, friendlyName,
        )
    }

    fun mdns(services: Set<String>, hostname: String, model: String): Clues {
        fun service(prefix: String, type: DeviceType, weight: Int) =
            services.firstOrNull { it.startsWith("$prefix.") }?.let { Evidence(Source.MDNS, Reason.MDNS, prefix, type, weight) }
        val byModel = when {
            model.startsWith("MacBook", true) -> DeviceType.LAPTOP
            model.startsWith("iPhone", true) || model.startsWith("iPad", true) -> DeviceType.PHONE
            model.startsWith("iMac", true) || model.startsWith("Macmini", true) || model.startsWith("MacPro", true) -> DeviceType.COMPUTER
            model.startsWith("AppleTV", true) || model.startsWith("AudioAccessory", true) -> DeviceType.IOT
            else -> null
        }
        val evidence = listOfNotNull(
            byModel?.let { Evidence(Source.MDNS, Reason.MDNS, model, it, 85) },
            service("_ipp", DeviceType.PRINTER, 85), service("_ipps", DeviceType.PRINTER, 85),
            service("_printer", DeviceType.PRINTER, 80), service("_pdl-datastream", DeviceType.PRINTER, 80),
            service("_axis-video", DeviceType.CAMERA, 90),
            service("_googlecast", DeviceType.IOT, 70), service("_hap", DeviceType.IOT, 70),
            service("_airplay", DeviceType.IOT, 40), service("_apple-mobdev2", DeviceType.PHONE, 60),
            service("_adisk", DeviceType.NAS, 55), service("_workstation", DeviceType.COMPUTER, 55),
        )
        return Clues(evidence, model = model, name = hostname)
    }

    fun web(title: String, server: String, realm: String, port: Int): Clues {
        val text = listOf(title, server, realm).filter { it.isNotEmpty() }.joinToString(" | ")
        val os = if (server.contains("Microsoft-IIS", true)) "Windows ($server)" else ""
        val found = signatures(text, Source.HTTP, Reason.WEB_PAGE).map { it.copy(detail = "$port: ${it.detail}") }
        return Clues(found, vendor(text), os = os)
    }

    private fun hostname(name: String): List<Evidence> {
        val host = name.lowercase().substringBefore('.')
        if (host.isEmpty()) return emptyList()
        val rules = listOf(
            "iphone|ipad|^android|galaxy|^pixel|redmi" to (DeviceType.PHONE to 45),
            "macbook|laptop|thinkpad" to (DeviceType.LAPTOP to 45),
            "^desktop-|imac|^pc-|-pc$" to (DeviceType.COMPUTER to 45),
            "^npi[0-9a-f]+|^brn[0-9a-f]+|printer" to (DeviceType.PRINTER to 45),
            "^nas\\b|diskstation" to (DeviceType.NAS to 40),
            "router|gateway" to (DeviceType.ROUTER to 35),
            "ipcam|camera" to (DeviceType.CAMERA to 40),
        )
        return rules.filter { Regex(it.first).containsMatchIn(host) }
            .map { Evidence(Source.NAME, Reason.HOSTNAME, name, it.second.first, it.second.second) }
    }

    /** One open port stays below the threshold on purpose: it is a hint, never a classification. */
    private fun ports(open: Set<Int>): List<Evidence> {
        val out = mutableListOf<Evidence>()
        fun hint(port: Int, type: DeviceType, weight: Int) {
            if (port in open) out.add(Evidence(Source.PORTS, Reason.PORT_HINT, "$port", type, weight))
        }
        hint(554, DeviceType.CAMERA, 15)
        hint(8554, DeviceType.CAMERA, 10)
        hint(37777, DeviceType.CAMERA, 25)
        hint(34567, DeviceType.NVR, 25)
        hint(9100, DeviceType.PRINTER, 25)
        hint(515, DeviceType.PRINTER, 20)
        hint(631, DeviceType.PRINTER, 20)
        hint(3389, DeviceType.COMPUTER, 25)
        hint(445, DeviceType.COMPUTER, 15)
        hint(62078, DeviceType.PHONE, 25)
        fun combination(type: DeviceType, weight: Int, vararg ports: Int) {
            if (ports.all { it in open }) {
                out.add(Evidence(Source.PORTS, Reason.PORT_COMBINATION, ports.joinToString("+"), type, weight))
            }
        }
        combination(DeviceType.COMPUTER, 50, 135, 445)
        combination(DeviceType.COMPUTER, 55, 445, 3389)
        combination(DeviceType.PRINTER, 40, 631, 9100)
        combination(DeviceType.PRINTER, 40, 515, 9100)
        combination(DeviceType.NAS, 40, 445, 2049)
        combination(DeviceType.NAS, 40, 445, 548)
        return out
    }

    private fun services(results: List<PortResult>): Clues {
        var out = Clues()
        for (p in results.filter { it.state == "OPEN" && it.protocol == "tcp" }) {
            if (p.service == "rtsp") {
                out += Clues(
                    listOf(Evidence(Source.RTSP, Reason.RTSP_SERVICE, "${p.port}", DeviceType.CAMERA, 35)),
                    vendor(p.banner),
                )
            }
            if (p.service == "ssh") {
                val os = listOf("Ubuntu", "Debian", "Raspbian", "FreeBSD", "Windows").firstOrNull { p.banner.contains(it, true) }
                if (os != null) out += Clues(os = "$os (${p.banner})")
                if (os == "Windows") {
                    out += Clues(listOf(Evidence(Source.BANNER, Reason.SERVICE_BANNER, p.banner, DeviceType.COMPUTER, 55)))
                }
            }
        }
        return out
    }

    private fun level(score: Int) = when {
        score >= 80 -> Confidence.HIGH
        score >= 50 -> Confidence.MEDIUM
        score >= 30 -> Confidence.LOW
        else -> Confidence.UNKNOWN
    }

    /** Pairs where the second is a more specific form of the first. */
    private val REFINES = mapOf(
        DeviceType.CAMERA to DeviceType.NVR, DeviceType.COMPUTER to DeviceType.LAPTOP, DeviceType.ROUTER to DeviceType.MODEM,
    )

    fun identify(results: List<PortResult>, passive: Clues, hostName: String = ""): Identification {
        val open = results.filter { it.state == "OPEN" && it.protocol == "tcp" }.map { it.port }.toSet()
        var clues = passive + services(results)
        clues += Clues((hostname(hostName) + hostname(passive.name) + ports(open)).distinct())

        val scores = clues.evidence.filter { it.type != null }.groupBy { it.type!! }.mapValues { (_, list) ->
            val best = list.groupBy { it.source }.map { (_, same) -> same.maxOf { it.weight } }.sortedDescending()
            minOf(100, best.first() + best.drop(1).sum() / 2)
        }
        var top = scores.maxByOrNull { it.value } ?: return Identification(DeviceType.UNKNOWN, Confidence.UNKNOWN, 0, clues)
        var type = top.key
        var score = top.value
        val specific = REFINES[type]
        if (specific != null && (scores[specific] ?: 0) >= 50) {
            type = specific
            score = maxOf(score, scores.getValue(specific))
        }
        if (score < 30) return Identification(DeviceType.UNKNOWN, Confidence.UNKNOWN, score, clues)
        var confidence = level(score)
        val rival = scores.filterKeys {
            it != type && REFINES[it] != type && REFINES[type] != it
        }.values.maxOrNull() ?: 0
        if (score - rival < 10 && confidence != Confidence.LOW) {
            confidence = Confidence.values()[confidence.ordinal + 1]
        }
        return Identification(type, confidence, score, clues)
    }
}
