package com.cwmoriarty.silvercast.service

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class NetworkAddressSelectorTest {

    @Test
    fun `prefers wlan0 private IPv4 over VPN tun0 and cellular rmnet0`() {
        val candidates = listOf(
            NetworkInterfaceCandidate("tun0", "10.8.0.2"),
            NetworkInterfaceCandidate("rmnet_data0", "100.64.12.5"),
            NetworkInterfaceCandidate("wlan0", "192.168.1.42")
        )
        assertEquals("192.168.1.42", NetworkAddressSelector.selectPreferredIpv4(candidates))
    }

    @Test
    fun `prefers eth0 when wlan0 is absent`() {
        val candidates = listOf(
            NetworkInterfaceCandidate("tun0", "10.8.0.2"),
            NetworkInterfaceCandidate("eth0", "192.168.10.20")
        )
        assertEquals("192.168.10.20", NetworkAddressSelector.selectPreferredIpv4(candidates))
    }

    @Test
    fun `falls back to 127_0_0_1 when no candidates exist`() {
        assertEquals("127.0.0.1", NetworkAddressSelector.selectPreferredIpv4(emptyList()))
    }
}
