package com.arthurkun21.adam.samples.desktop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class MainScreenStateTest {
    @Test
    fun testPollingKeepsSelectedDeviceWhileOnline() {
        val devices = listOf("emulator-5554", "usb")
        assertEquals("emulator-5554", selectDevice("emulator-5554", devices))
        assertEquals("usb", selectDevice("offline", devices))
        assertNull(selectDevice("usb", emptyList()))
    }

    @Test
    fun testInvalidPortsDisableActions() {
        val state = MainScreenState(port = "0", pairingPort = "65536", pairingCode = "123456")
        assertFalse(state.canConnect)
        assertFalse(state.canPair)
    }
}
