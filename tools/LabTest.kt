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

    println("failures: $failures")
    exitProcess(if (failures == 0) 0 else 1)
}
