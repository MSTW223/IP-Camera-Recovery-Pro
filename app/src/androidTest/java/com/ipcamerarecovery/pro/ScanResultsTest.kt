package com.ipcamerarecovery.pro

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ipcamerarecovery.pro.core.*
import com.ipcamerarecovery.pro.ui.screens.DeviceDetailScreen
import com.ipcamerarecovery.pro.ui.screens.ScanResults
import com.ipcamerarecovery.pro.ui.theme.IPCameraRecoveryProTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket

/** Runs on an emulator. The device records below are test input only. */
@RunWith(AndroidJUnit4::class)
class ScanResultsTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)

    private fun device(ip: String, ports: List<PortResult>, clues: Clues = Clues()) =
        Device(Host(ip, "ICMP", 3, "", ports, ""), Identify.identify(ports, clues), 1, 2)

    private val camera = device(
        "192.168.1.20",
        listOf(
            PortResult(80, "tcp", "OPEN", "http", "", 1), PortResult(554, "tcp", "OPEN", "rtsp", "", 1),
            PortResult(23, "tcp", "CLOSED", "telnet?", "", 1), PortResult(8899, "tcp", "FILTERED", "unknown?", "", 1),
        ),
        Identify.onvif("dn:NetworkVideoTransmitter", "", "Door"),
    )
    private val silent = device("192.168.1.30", listOf(PortResult(21, "tcp", "CLOSED", "ftp?", "", 1)))

    private fun none(part: String) = rule.onAllNodes(hasText(part, substring = true), useUnmergedTree = true).assertCountEquals(0)

    @Test
    fun resultsShowOpenPortsOnlyAndCanBeSearched() {
        val filter = ResultFilter()
        var opened = ""
        rule.setContent { IPCameraRecoveryProTheme { ScanResults(listOf(camera, silent), filter, { opened = it.ip }) } }

        rule.onNode(hasText("80 http", substring = true), useUnmergedTree = true).assertExists()
        rule.onNode(hasText(text(R.string.no_open_ports), substring = true), useUnmergedTree = true).assertExists()
        for (hidden in listOf("CLOSED", "FILTERED", "8899", "telnet", "ftp")) none(hidden)

        rule.onNodeWithTag("expand-192.168.1.20").performClick()
        rule.onNode(hasText("tcp/554", substring = true), useUnmergedTree = true).assertExists()
        for (hidden in listOf("CLOSED", "FILTERED", "8899", "telnet")) none(hidden)

        rule.onNodeWithTag("search").performTextInput("1.30")
        rule.onNodeWithTag("device-192.168.1.20").assertDoesNotExist()
        rule.onNodeWithTag("device-192.168.1.30").performClick()
        rule.runOnIdle { assertEquals("192.168.1.30", opened) }
    }

    @Test
    fun closedPortsNeedTheDiagnosticsButton() {
        rule.setContent { IPCameraRecoveryProTheme { DeviceDetailScreen(camera, {}, {}) } }
        none("CLOSED")
        rule.onNodeWithTag("details").performScrollToNode(hasTestTag("diagnostics"))
        rule.onNodeWithTag("diagnostics").performClick()
        rule.onNodeWithTag("details").performScrollToNode(hasText("23/TCP", substring = true))
        rule.onNode(hasText("23/TCP", substring = true), useUnmergedTree = true).assertExists()
    }

    @Test
    fun realLoopbackScanOnAndroid() {
        ServerSocket(0).use { server ->
            val closed = ServerSocket(0).use { it.localPort }
            var devices by mutableStateOf<List<Device>?>(null)
            val hosts = Scanner.scan(listOf("127.0.0.1"), listOf(server.localPort, closed), false, Control(1000)) { _, _ -> }
            devices = hosts.map { Device(it, Identify.identify(it.ports, Clues()), 1, 2) }
            assertEquals(DeviceType.UNKNOWN, devices!!.single().identification.type)
            rule.setContent { IPCameraRecoveryProTheme { ScanResults(devices, ResultFilter(), {}) } }
            rule.onNode(hasText("${server.localPort} ", substring = true), useUnmergedTree = true).assertExists()
            none("$closed ")
        }
    }
}
