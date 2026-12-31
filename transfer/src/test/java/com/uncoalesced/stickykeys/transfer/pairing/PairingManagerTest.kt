// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.pairing

import com.uncoalesced.stickykeys.transfer.crypto.CryptoManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class PairingManagerTest {
    @Test(expected = IllegalStateException::class)
    fun `generatePairingToken throws when local IP is unavailable`() {
        val discovery = mock(NetworkDiscoveryManager::class.java)
        `when`(discovery.getLocalIpAddress()).thenReturn(null)
        val manager = PairingManager(CryptoManager(), discovery)

        manager.generatePairingToken(port = 5555)
    }

    @Test
    fun `verifyAndAcceptToken rejects malformed and expired tokens`() {
        val discovery = mock(NetworkDiscoveryManager::class.java)
        `when`(discovery.getLocalIpAddress()).thenReturn("192.168.1.10")
        val senderCrypto = CryptoManager()
        val receiverManager = PairingManager(CryptoManager(), discovery)

        val malformed = receiverManager.verifyAndAcceptToken("not-json")
        assertTrue(malformed.isFailure)

        val expiredToken =
            PairingToken(
                publicKeyBase64 = senderCrypto.generateEphemeralKeyPair(),
                ip = "192.168.1.10",
                port = 5555,
                timestamp = System.currentTimeMillis() - (6 * 60 * 1000L),
                authSecret = "c2VjcmV0",
            ).toJsonString()
        val expired = receiverManager.verifyAndAcceptToken(expiredToken)
        assertTrue(expired.isFailure)
        assertEquals("Pairing code has expired", expired.exceptionOrNull()?.message)
    }

    @Test
    fun `verifyAndAcceptToken accepts fresh token and derives shared secret`() {
        val discovery = mock(NetworkDiscoveryManager::class.java)
        `when`(discovery.getLocalIpAddress()).thenReturn("192.168.1.10")
        val senderManager = PairingManager(CryptoManager(), discovery)
        val receiverManager = PairingManager(CryptoManager(), discovery)

        val tokenJson = senderManager.generatePairingToken(port = 5555)
        val accepted = receiverManager.verifyAndAcceptToken(tokenJson)

        assertTrue(accepted.isSuccess)
        assertNotNull(receiverManager.getSharedSecret())
        assertTrue(receiverManager.getSharedSecret()!!.isNotEmpty())
    }
}
