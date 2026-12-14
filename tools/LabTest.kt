// JVM integration test of the core engines. See tools/lab-test.sh
import com.ipcamerarecovery.pro.core.*
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.system.exitProcess

private var failures = 0
private fun check(name: String, ok: Boolean, detail: Any? = "") {
    println((if (ok) "PASS " else "FAIL ") + name + if (ok) "" else "  -> $detail")
    if (!ok) failures++
}
private fun rejects(block: () -> Unit) = try { block(); false } catch (e: IllegalArgumentException) { true }

fun main(args: Array<String>) {
    val camPort = args[0].toInt()
    val rtspPort = args[1].toInt()
    val password = "s3cret!"

    check("scope private only", Scope.parseTargets("192.168.1.0/24").size == 254 && Scope.parseTargets("10.0.0.1-5").size == 5 &&
        listOf("8.8.8.8", "10.0.0.0/8", "abc", "", "192.168.1.9-1", "1.1.1.0/24").all { rejects { Scope.parseTargets(it) } })
    check("ports", Ports.TOP100.toSet().size == 100 && Ports.parse("80,1000–1002") == listOf(80, 1000, 1001, 1002) && rejects { Ports.parse("70000") })

    val server = ServerSocket(0)
    val closed = ServerSocket(0).use { it.localPort }
    val hosts = Scanner.scan(listOf("127.0.0.1"), listOf(server.localPort, closed), false, Control(1000)) { _, _ -> }
    check("tcp open/closed", hosts.single().ports.associate { it.port to it.state } ==
        mapOf(server.localPort to "OPEN", closed to "CLOSED"), hosts)
    server.close()
    val udp = DatagramSocket(0)
    val udpPort = udp.localPort
    check("udp open|filtered", Scanner.udp("127.0.0.1", udpPort, 400).first == "OPEN|FILTERED")
    udp.close()
    check("udp closed", Scanner.udp("127.0.0.1", udpPort, 400).first == "CLOSED")
    check("detect rtsp", Scanner.detect("127.0.0.1", rtspPort).first == "rtsp")
    check("detect http", Scanner.detect("127.0.0.1", camPort).first.startsWith("http"))

    val reference = CameraGroup(count = 4, bitrate = 4.0)
    val r = StorageCalculator.calculate(listOf(reference), 1, 4.0)
    check("storage reference", r.dailyGb == 172.8 && "%.1f".format(r.days) == "23.1" && "%.2f".format(r.neededNominalTb) == "5.18", r)
    check("storage raid", StorageCalculator.usableGb(4, 4.0, "RAID5") == 12000.0 && StorageCalculator.usableGb(4, 4.0, "RAID10") == 8000.0 &&
        rejects { StorageCalculator.usableGb(2, 4.0, "RAID5") })

    val match = """<e:Envelope xmlns:e="http://www.w3.org/2003/05/soap-envelope" xmlns:d="http://schemas.xmlsoap.org/ws/2005/04/discovery"><e:Body><d:ProbeMatches><d:ProbeMatch><d:Types>dn:NetworkVideoTransmitter</d:Types><d:Scopes>onvif://www.onvif.org/name/Lab%20Cam</d:Scopes><d:XAddrs>http://127.0.0.1:8000/onvif/device_service</d:XAddrs></d:ProbeMatch></d:ProbeMatches></e:Body></e:Envelope>""".toByteArray()
    val responder = DatagramSocket(0)
    thread(isDaemon = true) {
        val p = DatagramPacket(ByteArray(9000), 9000)
        responder.receive(p)
        responder.send(DatagramPacket(match, match.size, p.socketAddress))
    }
    val found = Discovery.onvif(1000, InetSocketAddress("127.0.0.1", responder.localPort))
    check("ws-discovery reply", found.singleOrNull()?.name == "Lab Cam", found)

    val x = Extractor.extract("127.0.0.1", camPort, "admin", password)
    check("extract auth", x.status == "Authentication Success" && x.deviceType == "NVR/DVR", x)
    check("extract channels main/sub", x.streams.map { it.channel to it.type } == listOf(1 to "Main", 1 to "Sub", 2 to "Main"), x.streams)
    check("extract validation", x.streams.isNotEmpty() && x.streams.all {
        it.validation.stages().all { s -> s.second.startsWith("PASS") } && it.url.startsWith("rtsp://127.0.0.1:$rtspPort/") }, x.streams)
    check("no password in result", password !in x.toString())
    val bad = Extractor.extract("127.0.0.1", camPort, "admin", "nope")
    check("wrong password", bad.status == "Unauthorized" && bad.streams.isEmpty(), bad)
    val v = Rtsp.validate("rtsp://127.0.0.1:$rtspPort/ch1", "admin", "nope")
    check("rtsp wrong password", v.auth.startsWith("FAIL") && v.stream == "NOT TESTED", v)
    check("rtsp missing stream", Rtsp.validate("rtsp://127.0.0.1:$rtspPort/nothing", "admin", password).describe.startsWith("FAIL"))

    val dev = OnvifClient("127.0.0.1", camPort, "admin", password).connect()
    check("ptz presets/move", dev.presets("c1-main").single().name == "Door" && runCatching {
        dev.move("c1-main", 0.5f, 0f, 0f); dev.stop("c1-main"); dev.gotoPreset("c1-main", "1") }.isSuccess)
    check("url helpers", Rtsp.withCredentials("rtsp://a:b@1.2.3.4/x", "u@", "p:/") == "rtsp://u%40:p%3A%2F@1.2.3.4/x" &&
        Rtsp.masked("rtsp://1.2.3.4/x", "u") == "rtsp://u:****@1.2.3.4/x")

    identification(camPort)

    println("failures: $failures")
    exitProcess(if (failures == 0) 0 else 1)
}

private fun open(vararg ports: Int) = ports.map { PortResult(it, "tcp", "OPEN", "unknown?", "", 1) }

private fun udpOnce(reply: ByteArray): InetSocketAddress {
    val socket = DatagramSocket(0)
    thread(isDaemon = true) {
        val p = DatagramPacket(ByteArray(4096), 4096)
        socket.receive(p)
        socket.send(DatagramPacket(reply, reply.size, p.socketAddress))
    }
    return InetSocketAddress("127.0.0.1", socket.localPort)
}

private fun httpServer(reply: (String) -> String): ServerSocket {
    val server = ServerSocket(0)
    thread(isDaemon = true) {
        while (true) {
            server.accept().use {
                val line = it.getInputStream().bufferedReader().readLine().orEmpty()
                it.getOutputStream().write(reply(line.split(" ").getOrElse(1) { "/" }).toByteArray())
            }
        }
    }
    return server
}

private fun identification(camPort: Int) {
    fun id(clues: Clues = Clues(), ports: List<PortResult> = emptyList(), name: String = "") = Identify.identify(ports, clues, name)
    fun show(i: Identification) = "${i.type}/${i.confidence}"

    // one port never classifies a device
    for (port in listOf(22, 80, 443, 554, 8000, 3389, 9100, 37777, 62078)) {
        val r = id(ports = open(port))
        check("single port $port stays unknown", r.type == DeviceType.UNKNOWN && r.confidence == Confidence.UNKNOWN, show(r))
    }
    val camera = id(Identify.onvif("dn:NetworkVideoTransmitter", "onvif://www.onvif.org/name/HIKVISION onvif://www.onvif.org/hardware/DS-2CD", "HIKVISION"), open(80, 554))
    check("scenario 1 camera", camera.type == DeviceType.CAMERA && camera.confidence == Confidence.HIGH && camera.clues.manufacturer == "Hikvision", camera)
    val nvr = id(Identify.sadp("DS-7608NI-K2", "aa:bb:cc:dd:ee:ff") + Identify.onvif("dn:NetworkVideoTransmitter", "", ""), open(80, 554, 8000))
    check("scenario 2 nvr", nvr.type == DeviceType.NVR && nvr.confidence == Confidence.HIGH && nvr.clues.mac.isNotEmpty(), show(nvr))
    val router = id(Identify.gateway("192.168.1.1") + Identify.upnp(listOf("urn:schemas-upnp-org:device:InternetGatewayDevice:1"), "Home Router", "TP-Link", "Archer"), open(53, 80))
    check("scenario 3 router", router.type == DeviceType.ROUTER && router.confidence == Confidence.HIGH, show(router))
    check("gateway alone is medium", id(Identify.gateway("192.168.1.1")).let { it.type == DeviceType.ROUTER && it.confidence == Confidence.MEDIUM })
    val pc = id(ports = open(135, 139, 445), name = "DESKTOP-4F2K.lan")
    check("scenario 4 computer", pc.type == DeviceType.COMPUTER && pc.confidence == Confidence.MEDIUM, show(pc))
    check("laptop by model", id(Identify.mdns(emptySet(), "mac", "MacBookPro18,1")).type == DeviceType.LAPTOP)
    val phone = id(ports = open(62078), name = "Alis-iPhone")
    check("scenario 5 phone", phone.type == DeviceType.PHONE && phone.confidence != Confidence.HIGH, show(phone))
    check("own phone", id(Identify.self("10.0.0.2")).confidence == Confidence.HIGH)
    val unknown = id(ports = open(1234, 5678), name = "device-7")
    check("scenario 6 unknown", unknown.type == DeviceType.UNKNOWN && unknown.clues.manufacturer.isEmpty() && unknown.clues.os.isEmpty(), unknown)
    check("scenario 7 no open ports", id(ports = listOf(PortResult(80, "tcp", "CLOSED", "http?", "", 1), PortResult(554, "tcp", "FILTERED", "rtsp?", "", 1))).type == DeviceType.UNKNOWN)
    val printer = id(Identify.mdns(setOf("_ipp._tcp.local"), "printer", ""), open(80, 515, 631, 9100))
    check("scenario 8 many ports", printer.type == DeviceType.PRINTER && printer.confidence == Confidence.HIGH, show(printer))
    val rtspOnly = id(ports = listOf(PortResult(554, "tcp", "OPEN", "rtsp", "", 1)))
    check("rtsp alone is low", rtspOnly.type == DeviceType.CAMERA && rtspOnly.confidence == Confidence.LOW, show(rtspOnly))
    check("closed rtsp is no evidence", id(ports = listOf(PortResult(554, "tcp", "CLOSED", "rtsp", "", 1))).clues.evidence.isEmpty())

    val page = httpServer { path ->
        if (path == "/") "HTTP/1.0 302 Found\r\nLocation: /login\r\n\r\n"
        else "HTTP/1.0 200 OK\r\nServer: lighttpd\r\n\r\n<html><title>DiskStation - Synology</title></html>"
    }
    val web = WebProbe.clues("127.0.0.1", page.localPort)
    check("web page signature", id(web).type == DeviceType.NAS && web.manufacturer == "Synology", web)

    val description = """<?xml version="1.0"?><root xmlns="urn:schemas-upnp-org:device-1-0"><device><deviceType>urn:schemas-upnp-org:device:InternetGatewayDevice:1</deviceType><friendlyName>Lab Gateway</friendlyName><manufacturer>ZTE</manufacturer><modelName>F670</modelName></device></root>"""
    val upnpServer = httpServer { "HTTP/1.0 200 OK\r\n\r\n$description" }
    val ssdp = Ssdp.search(setOf("127.0.0.1"), 900, udpOnce(
        "HTTP/1.1 200 OK\r\nST: upnp:rootdevice\r\nLOCATION: http://127.0.0.1:${upnpServer.localPort}/d.xml\r\n\r\n".toByteArray()))
    check("ssdp description", ssdp["127.0.0.1"]?.let { id(it).type == DeviceType.ROUTER && it.name == "Lab Gateway" } == true, ssdp)
    check("ssdp never leaves the device", Ssdp.describe("127.0.0.1", "http://10.9.9.9/d.xml") == Clues())
    check("upnp rejects entities", Ssdp.describe("127.0.0.1", "http://127.0.0.1:${httpServer { "HTTP/1.0 200 OK\r\n\r\n<!DOCTYPE a><a/>" }.localPort}/") == Clues())

    // PTR answer with a compressed name, then TXT with a model
    val out = java.io.ByteArrayOutputStream()
    out.write(byteArrayOf(0, 0, -124, 0, 0, 0, 0, 2, 0, 0, 0, 0))
    fun label(s: String) { out.write(s.length); out.write(s.toByteArray()) }
    label("_ipp"); label("_tcp"); label("local"); out.write(0)
    out.write(byteArrayOf(0, 12, 0, 1, 0, 0, 0, 120, 0, 6)); label("Jet"); out.write(byteArrayOf(-64, 12))
    out.write(byteArrayOf(-64, 12, 0, 16, 0, 1, 0, 0, 0, 120, 0, 9)); label("model=X1")
    val packet = out.toByteArray()
    val answer = Mdns.parse(packet)
    check("mdns parse", answer?.services == setOf("_ipp._tcp.local") && answer.model == "X1", answer)
    check("mdns truncated", (0 until packet.size).all { Mdns.parse(packet, it)?.model != "X1" })
    val loop = byteArrayOf(0, 0, -124, 0, 0, 0, 0, 1, 0, 0, 0, 0, -64, 12, 0, 12, 0, 1, 0, 0, 0, 1, 0, 0)
    check("mdns pointer loop", Mdns.parse(loop) == null)
    check("mdns search", Mdns.search(setOf("127.0.0.1"), 900, udpOnce(packet))["127.0.0.1"]?.let { id(it).type == DeviceType.PRINTER } == true)

    val net = LocalNetwork("192.168.50.37", 23, "192.168.50.1")
    check("subnet", net.subnet == "192.168.50.0/23" && net.defaultTargets() == "192.168.50.0/23" && net.contains("192.168.51.9") && !net.contains("192.168.52.1"), net.subnet)
    check("large subnet limited", LocalNetwork("10.1.2.3", 8, "10.0.0.1").defaultTargets() == "10.1.2.0/24")

    fun device(ip: String, name: String, ports: List<PortResult>, clues: Clues) =
        Device(Host(ip, "ICMP", 1, name, ports, ""), Identify.identify(ports, clues, name), 1, 2)
    val list = listOf(
        device("192.168.1.20", "cam-door", open(80, 554), Identify.onvif("dn:NetworkVideoTransmitter", "", "")),
        device("192.168.1.3", "", open(1, 2, 3), Clues()),
        device("192.168.1.100", "gw", open(80), Identify.gateway("192.168.1.100")),
    )
    check("sort by ip", list.view("", null, false, DeviceSort.IP).map { it.ip.substringAfterLast('.') } == listOf("3", "20", "100"))
    check("sort by open ports", list.view("", null, false, DeviceSort.OPEN_PORTS).map { it.ip.substringAfterLast('.') } == listOf("3", "20", "100"))
    check("sort by type", list.view("", null, false, DeviceSort.TYPE).map { it.identification.type } == listOf(DeviceType.CAMERA, DeviceType.ROUTER, DeviceType.UNKNOWN))
    check("search", list.view("DOOR", null, false, DeviceSort.IP).single().ip == "192.168.1.20" && list.view("1.100", null, false, DeviceSort.IP).size == 1)
    check("filter", list.view("", DeviceType.ROUTER, false, DeviceSort.IP).size == 1 && list.view("", null, true, DeviceSort.IP).size == 2)

    val seen = mutableListOf<List<Host>>()
    val server = ServerSocket(0)
    Scanner.scan(listOf("127.0.0.1"), listOf(server.localPort, camPort), false, Control(1000), partial = { seen.add(it) }) { _, _ -> }
    check("partial results", seen.isNotEmpty(), seen)
    server.close()
}
