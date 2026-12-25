package com.example.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LanNetworksTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = shadowOf(context.getSystemService(ConnectivityManager::class.java))

    @Test
    fun theNetworkIsFollowed_onlyWhileCollected() = runTest {
        noNetwork(context)
        val seen = mutableListOf<Network?>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { lanNetworks(context).toList(seen) }
        assertEquals(listOf<Network?>(null), seen)
        val callback = manager.networkCallbacks.single()

        addWifiNetwork(context)
        val wifi = lanNetwork(context)!!
        callback.onAvailable(wifi)
        assertNotNull(seen.last())
        callback.onLost(wifi)
        assertNull(seen.last())

        job.cancel()
        testScheduler.runCurrent()
        assertEquals(0, manager.networkCallbacks.size)
    }
}
