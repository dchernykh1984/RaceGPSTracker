package com.dchernykh.racegpstracker.send

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
class NetworksTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = shadowOf(context.getSystemService(ConnectivityManager::class.java))
    private val mobile = ShadowNetwork.newInstance(1)
    private var links = 0

    private fun capabilities(suspended: Boolean): NetworkCapabilities =
        ShadowNetworkCapabilities.newInstance().also {
            if (!suspended) shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED)
        }

    /** The gorge itself: Android keeps a mobile network that lost its signal, and calls it back with no onAvailable. */
    @Test
    fun aMobileNetworkWithItsSignalAgainIsALinkBackAsANewOneIs() {
        val stop = Networks(context).watch { links++ }
        val system = manager.networkCallbacks.single()
        system.onAvailable(mobile)
        assertEquals(1, links)
        system.onCapabilitiesChanged(mobile, capabilities(suspended = false))
        assertEquals(1, links) // told with any network that comes, and of a change of its strength
        repeat(2) { system.onCapabilitiesChanged(mobile, capabilities(suspended = true)) }
        assertEquals(1, links)
        repeat(2) { system.onCapabilitiesChanged(mobile, capabilities(suspended = false)) }
        assertEquals(2, links)
        system.onCapabilitiesChanged(mobile, capabilities(suspended = true))
        system.onLost(mobile)
        system.onAvailable(mobile)
        system.onCapabilitiesChanged(mobile, capabilities(suspended = false))
        assertEquals(3, links) // lost and come again: said once
        stop()
        assertTrue(manager.networkCallbacks.isEmpty())
    }
}
