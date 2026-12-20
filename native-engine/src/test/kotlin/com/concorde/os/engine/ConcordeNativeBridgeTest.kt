package com.concorde.os.engine

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ConcordeNativeBridgeTest {

    @Before
    fun setUp() {
        ConcordeNativeBridge.clearSimulatedStateForTesting()
    }

    @After
    fun tearDown() {
        ConcordeNativeBridge.clearSimulatedStateForTesting()
    }

    @Test
    fun `jvm fallback lifecycle initializes starts dispatches and stops cleanly`() {
        assertFalse(ConcordeNativeBridge.isNativeLoaded)

        val initRc = ConcordeNativeBridge.initContainer(
            vmId = "oxygen-vm-1",
            rootfsDir = "/data/user/0/com.concorde.os/files/vms/oxygen-vm-1/rootfs",
            nativeLibDir = "/data/app/com.concorde.os/lib/arm64",
            socketDir = "/data/user/0/com.concorde.os/files/vms/oxygen-vm-1/run",
            ramLimitMb = 4096
        )
        assertEquals(ConcordeNativeBridge.STATUS_OK, initRc)

        val startRc = ConcordeNativeBridge.startGuest(
            vmId = "oxygen-vm-1",
            initPath = "/init.concorde.rc",
            envVars = arrayOf("CONCORDE_TRINITY_MODE=PERFORMANCE")
        )
        assertEquals(ConcordeNativeBridge.STATUS_OK, startRc)

        val duplicateStart = ConcordeNativeBridge.startGuest(
            vmId = "oxygen-vm-1",
            initPath = "/init.concorde.rc"
        )
        assertEquals(ConcordeNativeBridge.STATUS_ALREADY_RUNNING, duplicateStart)

        val touchRc = ConcordeNativeBridge.dispatchTouchEvent(
            vmId = "oxygen-vm-1",
            action = 0,
            pointerId = 0,
            x = 540.0f,
            y = 1200.0f,
            pressure = 1.0f,
            eventTimeNs = 123_456_789L
        )
        assertEquals(ConcordeNativeBridge.STATUS_OK, touchRc)

        val keyRc = ConcordeNativeBridge.dispatchKeyEvent(
            vmId = "oxygen-vm-1",
            action = 0,
            keyCode = 3,
            metaState = 0,
            eventTimeNs = 123_456_999L
        )
        assertEquals(ConcordeNativeBridge.STATUS_OK, keyRc)

        val rpcReply = ConcordeNativeBridge.sendControlMessage(
            vmId = "oxygen-vm-1",
            jsonPayload = """{"jsonrpc":"2.0","id":"req-42","method":"fluid_cloud.ping","params":{}}"""
        )
        assertTrue(rpcReply.contains("\"id\":\"req-42\""))
        assertTrue(rpcReply.contains("\"status\":\"delivered\""))

        val metrics = ConcordeNativeBridge.getTrinityMetricsJson("oxygen-vm-1")
        assertTrue(metrics.contains("\"vmId\":\"oxygen-vm-1\""))
        assertTrue(metrics.contains("\"state\":\"RUNNING\""))
        assertTrue(metrics.contains("\"allocatedRamMb\":4096"))
        assertTrue(metrics.contains("\"thermalCelsius\":"))

        val stopRc = ConcordeNativeBridge.stopGuest("oxygen-vm-1", forceKill = false)
        assertEquals(ConcordeNativeBridge.STATUS_OK, stopRc)

        val postStopMetrics = ConcordeNativeBridge.getTrinityMetricsJson("oxygen-vm-1")
        assertTrue(postStopMetrics.contains("\"state\":\"STOPPED\""))
    }

    @Test
    fun `rejects path traversal and out of range ram allocation`() {
        val traversalRc = ConcordeNativeBridge.initContainer(
            vmId = "bad-vm",
            rootfsDir = "/data/user/0/com.concorde.os/../../system",
            nativeLibDir = "/data/app/lib/arm64",
            socketDir = "/data/user/0/com.concorde.os/run",
            ramLimitMb = 2048
        )
        assertEquals(ConcordeNativeBridge.STATUS_INVALID_ARGUMENT, traversalRc)

        val lowRamRc = ConcordeNativeBridge.initContainer(
            vmId = "low-ram",
            rootfsDir = "/data/user/0/com.concorde.os/rootfs",
            nativeLibDir = "/data/app/lib/arm64",
            socketDir = "/data/user/0/com.concorde.os/run",
            ramLimitMb = 32
        )
        assertEquals(ConcordeNativeBridge.STATUS_INVALID_ARGUMENT, lowRamRc)

        assertEquals(
            ConcordeNativeBridge.STATUS_NOT_FOUND,
            ConcordeNativeBridge.startGuest("missing-vm", "/init.concorde.rc")
        )
    }
}
