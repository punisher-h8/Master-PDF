package com.example.sync

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.data.PcLink
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The waiter hooked to a real activity, the way MainActivity does it in onCreate. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PcWaiterLifecycleTest {

    private var started = 0
    private var waiting = 0
    private val link = PcLink(
        "Desk", "a".repeat(64), "token", 53317, emptyList(), "192.168.1.5", enabled = true, pairedAt = 1L
    )
    private val waiter = PcChangeWaiter(
        links = MutableStateFlow(link),
        client = { _, _ ->
            PcChangesApi {
                started++
                waiting++
                try {
                    awaitCancellation()
                } finally {
                    waiting--
                }
            }
        },
        findEndpoint = { null },
        lan = MutableStateFlow<Any?>("wifi"),
        onChanged = { true },
        onRevoked = {},
        onBackground = {},
        now = { 0L }
    )

    private val hook = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, state: Bundle?) {
            (activity as ComponentActivity).waitWhileStarted { waiter.run() }
        }

        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    private val application = ApplicationProvider.getApplicationContext<Application>()

    @After
    fun tearDown() = application.unregisterActivityLifecycleCallbacks(hook)

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun itWaitsOnlyWhileTheActivityIsStarted_andOnceAfterARecreate() {
        application.registerActivityLifecycleCallbacks(hook)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            idle()
            assertEquals(1, waiting)
            scenario.moveToState(Lifecycle.State.CREATED)
            idle()
            assertEquals(0, waiting)
            scenario.moveToState(Lifecycle.State.STARTED)
            idle()
            assertEquals(1, waiting)
            scenario.recreate()
            idle()
            assertEquals(1, waiting)
            assertEquals(3, started)
            scenario.moveToState(Lifecycle.State.DESTROYED)
            idle()
            assertEquals(0, waiting)
        }
    }
}
