package dev.koft.veladl.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkStateClassifierTest {

    @Test
    fun classify_disconnectedWhenNoInternet() {
        val snapshot = NetworkStateClassifier.classify(
            hasInternet = false,
            hasWifi = true,
            hasEthernet = false,
            hasCellular = true,
            hasVpn = false,
            isNotMetered = true,
            activeNetworkMetered = false,
        )
        assertEquals(NetworkSnapshot.DISCONNECTED, snapshot)
        assertFalse(snapshot.isCellular)
    }

    @Test
    fun classify_wifiAndEthernetTakePriorityOverVpnAndCellular() {
        val wifiWithVpn = NetworkStateClassifier.classify(
            hasInternet = true,
            hasWifi = true,
            hasEthernet = false,
            hasCellular = true,
            hasVpn = true,
            isNotMetered = true,
            activeNetworkMetered = false,
        )
        assertEquals(NetworkType.WIFI, wifiWithVpn.type)
        assertTrue(wifiWithVpn.isConnected)
        assertFalse(wifiWithVpn.isCellular)
        assertFalse(wifiWithVpn.isMetered)

        val ethernet = NetworkStateClassifier.classify(
            hasInternet = true,
            hasWifi = false,
            hasEthernet = true,
            hasCellular = false,
            hasVpn = false,
            isNotMetered = true,
            activeNetworkMetered = false,
        )
        assertEquals(NetworkType.WIFI, ethernet.type)
        assertFalse(ethernet.isCellular)
    }

    @Test
    fun classify_cellularIsDetectedAndMetered() {
        val cellular = NetworkStateClassifier.classify(
            hasInternet = true,
            hasWifi = false,
            hasEthernet = false,
            hasCellular = true,
            hasVpn = false,
            isNotMetered = false,
            activeNetworkMetered = true,
        )
        assertEquals(NetworkType.CELLULAR, cellular.type)
        assertTrue(cellular.isCellular)
        assertTrue(cellular.isMetered)
    }

    @Test
    fun classify_vpnOnlyFallsBackToMeteredness() {
        val meteredVpn = NetworkStateClassifier.classify(
            hasInternet = true,
            hasWifi = false,
            hasEthernet = false,
            hasCellular = false,
            hasVpn = true,
            isNotMetered = false,
            activeNetworkMetered = true,
        )
        assertEquals(NetworkType.CELLULAR, meteredVpn.type)
        assertTrue(meteredVpn.isCellular)

        val unmeteredVpn = NetworkStateClassifier.classify(
            hasInternet = true,
            hasWifi = false,
            hasEthernet = false,
            hasCellular = false,
            hasVpn = true,
            isNotMetered = true,
            activeNetworkMetered = false,
        )
        assertEquals(NetworkType.WIFI, unmeteredVpn.type)
        assertFalse(unmeteredVpn.isCellular)
    }

    @Test
    fun classify_unknownTransportMapsToOther() {
        val other = NetworkStateClassifier.classify(
            hasInternet = true,
            hasWifi = false,
            hasEthernet = false,
            hasCellular = false,
            hasVpn = false,
            isNotMetered = true,
            activeNetworkMetered = false,
        )
        assertEquals(NetworkType.OTHER, other.type)
        assertTrue(other.isConnected)
        assertFalse(other.isCellular)
    }
}
