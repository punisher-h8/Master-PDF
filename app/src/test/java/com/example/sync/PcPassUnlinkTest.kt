package com.example.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppPreferencesRepository
import com.example.data.FolioDatabase
import com.example.data.PcLink
import com.example.data.PdfRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Unlinking while a pass started by the waiter is in the middle of a download. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PcPassUnlinkTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = AppPreferencesRepository(context)
    private val database = Room.inMemoryDatabaseBuilder(context, FolioDatabase::class.java).build()
    private val pc = FakePc()

    @After
    fun tearDown() {
        PcPassRunner.shared.cancel()
        runBlocking { prefs.setPcLink(null) }
        database.close()
    }

    @Test
    fun unlink_doesNotWaitForTheDownload() = runBlocking {
        val dao = database.pdfDao()
        val repository = PdfRepository(context, dao, database.syncDao(), database.driveBackupDao())
        val engine = PcSyncEngine(
            context, repository, dao, database.syncDao(), prefs,
            clientFactory = { _, _ -> pc },
            findEndpoint = { _, _ -> PcEndpoint("192.168.1.5", 53317) },
            content = PcSyncContent(context, repository, dao)
        )
        prefs.setPcLink(PcLink("Desk", "a".repeat(64), "token", 53317, emptyList(), null, enabled = true, pairedAt = 1L))
        val downloading = CompletableDeferred<Unit>()
        pc.put("f1", "Big.pdf", "%PDF1 big")
        pc.beforeDownload = { downloading.complete(Unit); awaitCancellation() }
        val pass = PcPassRunner.shared.request { engine.runOnce().reachable }
        withTimeout(10_000) { downloading.await() }
        withContext(Dispatchers.IO) { withTimeout(10_000) { engine.unlink() } }
        assertNull(prefs.pcLinkFlow.first())
        assertFalse(withTimeout(10_000) { pass.await() })
    }
}
