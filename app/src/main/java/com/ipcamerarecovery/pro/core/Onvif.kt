package com.ipcamerarecovery.pro.core

import org.w3c.dom.Element
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory

class OnvifException(val status: String, detail: String = "") :
    Exception(if (detail.isEmpty()) status else "$status: $detail")

object Xml {
    fun parse(data: ByteArray): Element {
        val head = String(data, Charsets.ISO_8859_1)
        if ("<!DOCTYPE" in head || "<!ENTITY" in head) throw OnvifException("Invalid Response", "DTD not allowed")
        return try {
            DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                .newDocumentBuilder().parse(data.inputStream()).documentElement
        } catch (e: Exception) {
            throw OnvifException("Invalid Response", e.javaClass.simpleName)
        }
    }

    fun all(e: Element?, name: String): List<Element> {
        if (e == null) return emptyList()
        val nodes = e.getElementsByTagNameNS("*", name)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    fun first(e: Element?, name: String): Element? = all(e, name).firstOrNull()
    fun text(e: Element?, name: String): String = first(e, name)?.textContent?.trim().orEmpty()
    fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}

data class DiscoveredDevice(val ip: String, val types: String, val name: String, val xaddrs: List<String>, val via: String,
    val scopes: String = "", val mac: String = "")

/** WS-Discovery (ONVIF) and Hikvision SADP. Only real replies are returned. */
object Discovery {
    fun probe() = """<?xml version="1.0" encoding="UTF-8"?>
<e:Envelope xmlns:e="http://www.w3.org/2003/05/soap-envelope" xmlns:w="http://schemas.xmlsoap.org/ws/2004/08/addressing" xmlns:d="http://schemas.xmlsoap.org/ws/2005/04/discovery" xmlns:dn="http://www.onvif.org/ver10/network/wsdl">
<e:Header><w:MessageID>uuid:${UUID.randomUUID()}</w:MessageID><w:To>urn:schemas-xmlsoap-org:ws:2005:04:discovery</w:To>
<w:Action>http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</w:Action></e:Header>
<e:Body><d:Probe><d:Types>dn:NetworkVideoTransmitter</d:Types></d:Probe></e:Body></e:Envelope>"""

    private fun sadpProbe() =
        """<?xml version="1.0" encoding="utf-8"?><Probe><Uuid>${UUID.randomUUID()}</Uuid><Types>inquiry</Types></Probe>"""

    fun parseProbeMatches(data: ByteArray, ip: String): List<DiscoveredDevice> =
        Xml.all(Xml.parse(data), "ProbeMatch").map { m ->
            val scopes = Xml.text(m, "Scopes").split(Regex("\\s+"))
            val name = scopes.firstOrNull { "/name/" in it }?.substringAfter("/name/").orEmpty()
            val decoded = try {
                URLDecoder.decode(name.replace("+", "%2B"), "UTF-8")
            } catch (e: IllegalArgumentException) {
                name
            }
            DiscoveredDevice(ip, Xml.text(m, "Types"), decoded,
                Xml.text(m, "XAddrs").split(Regex("\\s+")).filter { it.isNotEmpty() }, "ONVIF",
                scopes = scopes.joinToString(" "))
        }

    private fun listen(message: String, target: InetSocketAddress, timeoutMs: Int, handle: (ByteArray, String) -> Unit) {
        DatagramSocket().use { socket ->
            socket.soTimeout = 300
            val bytes = message.toByteArray()
            repeat(2) { socket.send(DatagramPacket(bytes, bytes.size, target)) } // UDP may drop one
            val end = System.nanoTime() + timeoutMs * 1_000_000L
            while (System.nanoTime() < end) {
                val packet = DatagramPacket(ByteArray(65535), 65535)
                try {
                    socket.receive(packet)
                    handle(packet.data.copyOf(packet.length), packet.address.hostAddress ?: continue)
                } catch (e: SocketTimeoutException) {
                    continue
                } catch (e: OnvifException) {
                    continue
                }
            }
        }
    }

    fun onvif(timeoutMs: Int = 3000, target: InetSocketAddress = InetSocketAddress("239.255.255.250", 3702)): List<DiscoveredDevice> {
        val found = LinkedHashMap<String, DiscoveredDevice>()
        listen(probe(), target, timeoutMs) { data, ip ->
            parseProbeMatches(data, ip).forEach { found[ip] = it }
        }
        return found.values.toList()
    }

    fun sadp(timeoutMs: Int = 2000): List<DiscoveredDevice> {
        val found = LinkedHashMap<String, DiscoveredDevice>()
        listen(sadpProbe(), InetSocketAddress("239.255.255.250", 37020), timeoutMs) { data, ip ->
            val root = Xml.parse(data)
            val model = Xml.text(root, "DeviceDescription")
            if (root.localName == "ProbeMatch") found[ip] = DiscoveredDevice(ip, "", model, emptyList(), "Hikvision SADP",
                mac = Xml.text(root, "MAC"))
        }
        return found.values.toList()
    }
}

data class Profile(
    val token: String, val name: String, val source: String, val encoding: String, val width: Int,
    val height: Int, val fps: String, val bitrateKbps: String, val ptz: Boolean,
)

data class Preset(val token: String, val name: String)

/** ONVIF Device, Media, Media2 and PTZ services. */
class OnvifClient(
    private val host: String, private val port: Int, private val user: String, private val password: String,
    private val timeoutMs: Int = 6000,
) {
    private val services = HashMap<String, String>()
    private var offsetMs = 0L
    private val deviceUrl = "http://$host:$port/onvif/device_service"

    private fun utcFormat() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }

    /** Devices behind NAT report wrong addresses; credentials are never sent to another host. */
    private fun sameHost(url: String): String {
        val u = try { URI(url) } catch (e: Exception) { throw OnvifException("Invalid Response", "bad address") }
        val p = if (u.port > 0) ":${u.port}" else ""
        val query = u.rawQuery?.let { "?$it" }.orEmpty()
        return "${u.scheme}://$host$p${u.rawPath.orEmpty()}$query"
    }

    private fun security(): String {
        if (user.isEmpty()) return ""
        val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val created = utcFormat().format(Date(System.currentTimeMillis() + offsetMs))
        val digest = MessageDigest.getInstance("SHA-1").digest(nonce + created.toByteArray() + password.toByteArray())
        val b64 = Base64.getEncoder()
        val wsse = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-"
        return """<s:Header><Security s:mustUnderstand="1" xmlns="${wsse}wssecurity-secext-1.0.xsd"><UsernameToken><Username>${Xml.escape(user)}</Username><Password Type="${wsse}username-token-profile-1.0#PasswordDigest">${b64.encodeToString(digest)}</Password><Nonce EncodingType="${wsse}soap-message-security-1.0#Base64Binary">${b64.encodeToString(nonce)}</Nonce><Created xmlns="${wsse}wssecurity-utility-1.0.xsd">$created</Created></UsernameToken></Security></s:Header>"""
    }

    private fun post(url: String, body: ByteArray, authorization: String?): Triple<Int, ByteArray, List<String>> {
        val c = URL(url).openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.instanceFollowRedirects = false
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/soap+xml; charset=utf-8")
            authorization?.let { c.setRequestProperty("Authorization", it) }
            c.outputStream.use { it.write(body) }
            val code = c.responseCode
            val stream = if (code < 400) c.inputStream else c.errorStream
            val data = stream?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (out.size() < 4_000_000) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            } ?: ByteArray(0)
            val challenges = c.headerFields.entries.filter { it.key.equals("WWW-Authenticate", true) }.flatMap { it.value }
            return Triple(code, data, challenges)
        } finally {
            c.disconnect()
        }
    }

    private fun call(service: String, body: String, auth: Boolean = true): Element {
        val url = if (service == "tds") deviceUrl
        else services[service] ?: throw OnvifException("Service Not Supported", service)
        val envelope = ("""<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope" xmlns:tds="http://www.onvif.org/ver10/device/wsdl" xmlns:trt="$MEDIA" xmlns:tr2="$MEDIA2" xmlns:tptz="$PTZ" xmlns:tt="http://www.onvif.org/ver10/schema">""" +
            (if (auth) security() else "") + "<s:Body>$body</s:Body></s:Envelope>").toByteArray()
        val (code, data) = try {
            var reply = post(url, envelope, null)
            if (reply.first == 401 && auth && user.isNotEmpty()) { // some devices want HTTP Digest as well
                HttpAuth.header(reply.third, "POST", URI(url).rawPath, user, password)
                    ?.let { reply = post(url, envelope, it) }
            }
            reply.first to reply.second
        } catch (e: SocketTimeoutException) {
            throw OnvifException("Timeout")
        } catch (e: IOException) {
            throw OnvifException("Service Unavailable", e.javaClass.simpleName)
        }
        val raw = String(data, Charsets.UTF_8)
        if (code == 401 || "NotAuthorized" in raw || "FailedAuthentication" in raw) {
            throw OnvifException("Unauthorized", "the device rejected the credentials")
        }
        if (code == 404) throw OnvifException("ONVIF Not Supported")
        if (code >= 300) throw OnvifException("Service Fault", "HTTP $code")
        val root = Xml.parse(data)
        Xml.first(root, "Fault")?.let { throw OnvifException("Service Fault", Xml.text(it, "Text")) }
        return root
    }

    fun connect(): OnvifClient {
        val time = call("tds", "<tds:GetSystemDateAndTime/>", auth = false)
        Xml.first(time, "UTCDateTime")?.let { utc ->
            val d = Xml.first(utc, "Date")
            val t = Xml.first(utc, "Time")
            val values = listOf(d to "Year", d to "Month", d to "Day", t to "Hour", t to "Minute", t to "Second")
                .map { Xml.text(it.first, it.second).toIntOrNull() }
            if (values.all { it != null }) {
                val v = values.filterNotNull()
                val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
                calendar.clear()
                calendar.set(v[0], v[1] - 1, v[2], v[3], v[4], v[5])
                offsetMs = calendar.timeInMillis - System.currentTimeMillis()
            }
        }
        val names = mapOf(MEDIA to "trt", MEDIA2 to "tr2", PTZ to "tptz")
        try {
            val reply = call("tds", "<tds:GetServices><tds:IncludeCapability>false</tds:IncludeCapability></tds:GetServices>")
            for (s in Xml.all(reply, "Service")) {
                val key = names[Xml.text(s, "Namespace")] ?: continue
                services[key] = sameHost(Xml.text(s, "XAddr"))
            }
        } catch (e: OnvifException) {
            if (e.status != "Service Fault") throw e
        }
        if ("trt" !in services) { // older devices
            val caps = call("tds", "<tds:GetCapabilities><tds:Category>All</tds:Category></tds:GetCapabilities>")
            for ((tag, key) in listOf("Media" to "trt", "PTZ" to "tptz")) {
                val address = Xml.text(Xml.first(caps, tag), "XAddr")
                if (address.isNotEmpty()) services[key] = sameHost(address)
            }
        }
        return this
    }

    fun information(): LinkedHashMap<String, String> {
        val r = call("tds", "<tds:GetDeviceInformation/>")
        return linkedMapOf<String, String>().apply {
            for (k in listOf("Manufacturer", "Model", "FirmwareVersion", "SerialNumber", "HardwareId")) put(k, Xml.text(r, k))
        }
    }

    fun scopes(): String = Xml.all(call("tds", "<tds:GetScopes/>"), "ScopeItem").joinToString(" ") { it.textContent.trim() }

    private fun profile(p: Element, media2: Boolean): Profile {
        val enc = Xml.first(p, if (media2) "VideoEncoder" else "VideoEncoderConfiguration")
        val src = Xml.first(p, if (media2) "VideoSource" else "VideoSourceConfiguration")
        val rate = Xml.first(enc, "RateControl")
        val fps = Xml.text(enc, "FrameRateLimit").ifEmpty { rate?.getAttribute("FrameRateLimit").orEmpty() }
        return Profile(p.getAttribute("token"), Xml.text(p, "Name"), Xml.text(src, "SourceToken"),
            Xml.text(enc, "Encoding"), Xml.text(enc, "Width").toIntOrNull() ?: 0,
            Xml.text(enc, "Height").toIntOrNull() ?: 0, fps, Xml.text(enc, "BitrateLimit"),
            Xml.first(p, if (media2) "PTZ" else "PTZConfiguration") != null)
    }

    /** Prefers Media2 (needed for H.265) and falls back to Media. */
    fun profiles(): Pair<Boolean, List<Profile>> {
        if ("tr2" in services) {
            try {
                val r = call("tr2", "<tr2:GetProfiles><tr2:Type>All</tr2:Type></tr2:GetProfiles>")
                val list = Xml.all(r, "Profiles").map { profile(it, true) }
                if (list.isNotEmpty()) return true to list
            } catch (e: OnvifException) {
                if (e.status == "Unauthorized") throw e
            }
        }
        return false to Xml.all(call("trt", "<trt:GetProfiles/>"), "Profiles").map { profile(it, false) }
    }

    fun streamUri(token: String, media2: Boolean): String {
        val t = Xml.escape(token)
        val r = if (media2) {
            call("tr2", "<tr2:GetStreamUri><tr2:Protocol>RTSP</tr2:Protocol><tr2:ProfileToken>$t</tr2:ProfileToken></tr2:GetStreamUri>")
        } else {
            call("trt", "<trt:GetStreamUri><trt:StreamSetup><tt:Stream>RTP-Unicast</tt:Stream><tt:Transport><tt:Protocol>RTSP</tt:Protocol></tt:Transport></trt:StreamSetup><trt:ProfileToken>$t</trt:ProfileToken></trt:GetStreamUri>")
        }
        val uri = Xml.text(r, "Uri")
        if (!uri.startsWith("rtsp://")) throw OnvifException("Invalid Response", "no RTSP address returned")
        return sameHost(Rtsp.stripCredentials(uri))
    }

    fun presets(profile: String): List<Preset> {
        val r = call("tptz", "<tptz:GetPresets><tptz:ProfileToken>${Xml.escape(profile)}</tptz:ProfileToken></tptz:GetPresets>")
        return Xml.all(r, "Preset").map { Preset(it.getAttribute("token"), Xml.text(it, "Name")) }
    }

    /** A two second timeout means the camera stops even if the Stop command is lost. */
    fun move(profile: String, x: Float, y: Float, zoom: Float) {
        call("tptz", """<tptz:ContinuousMove><tptz:ProfileToken>${Xml.escape(profile)}</tptz:ProfileToken><tptz:Velocity><tt:PanTilt x="$x" y="$y"/><tt:Zoom x="$zoom"/></tptz:Velocity><tptz:Timeout>PT2S</tptz:Timeout></tptz:ContinuousMove>""")
    }

    fun stop(profile: String) {
        call("tptz", "<tptz:Stop><tptz:ProfileToken>${Xml.escape(profile)}</tptz:ProfileToken><tptz:PanTilt>true</tptz:PanTilt><tptz:Zoom>true</tptz:Zoom></tptz:Stop>")
    }

    fun gotoPreset(profile: String, preset: String) {
        call("tptz", "<tptz:GotoPreset><tptz:ProfileToken>${Xml.escape(profile)}</tptz:ProfileToken><tptz:PresetToken>${Xml.escape(preset)}</tptz:PresetToken></tptz:GotoPreset>")
    }

    companion object {
        private const val MEDIA = "http://www.onvif.org/ver10/media/wsdl"
        private const val MEDIA2 = "http://www.onvif.org/ver20/media/wsdl"
        private const val PTZ = "http://www.onvif.org/ver20/ptz/wsdl"
    }
}
