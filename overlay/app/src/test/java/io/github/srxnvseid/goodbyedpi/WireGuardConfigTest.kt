package io.github.srxnvseid.goodbyedpi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WireGuardConfigTest {
    private val validConfig = """
        [Interface]
        PrivateKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
        Address = 10.77.77.2/32
        DNS = 1.1.1.1
        MTU = 1420

        [Peer]
        PublicKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
        Endpoint = 198.51.100.1:51820
        AllowedIPs = 0.0.0.0/0
        PersistentKeepalive = 25
    """.trimIndent()

    @Test
    fun acceptsSinglePeerFullTunnelConfig() {
        val parsed = WireGuardManager.validateConfig(validConfig.toByteArray())
        assertEquals(1, parsed.getPeers().size)
    }

    @Test
    fun rejectsSplitTunnelConfig() {
        val split = validConfig.replace("0.0.0.0/0", "10.0.0.0/8")
        assertThrows(IllegalArgumentException::class.java) {
            WireGuardManager.validateConfig(split.toByteArray())
        }
    }

    @Test
    fun rejectsConfigWithoutAnEndpoint() {
        val missingEndpoint = validConfig.replace("Endpoint = 198.51.100.1:51820", "")
        assertThrows(IllegalArgumentException::class.java) {
            WireGuardManager.validateConfig(missingEndpoint.toByteArray())
        }
    }
}
