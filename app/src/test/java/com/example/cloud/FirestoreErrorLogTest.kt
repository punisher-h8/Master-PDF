package com.example.cloud

import com.google.firebase.firestore.FirebaseFirestoreException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FirestoreErrorLogTest {
    @Test
    fun theLog_saysWhatFailed_butNotForWhom() {
        ShadowLog.clear()
        val cause = FirebaseFirestoreException("users/alice/projects/p1 alice@example.com", FirebaseFirestoreException.Code.PERMISSION_DENIED)
        handleFirestoreError(IOException("users/alice", cause), OperationType.WRITE)
        val entry = ShadowLog.getLogs().single { it.tag == "FirestoreError" }
        assertEquals("write failed: PERMISSION_DENIED", entry.msg)
        assertEquals(null, entry.throwable)
        assertTrue(ShadowLog.getLogs().none { "alice" in it.msg.orEmpty() })
    }

    @Test
    fun refusals_areToldApartFromTheNetwork() {
        assertTrue(firestoreFailure(FirebaseFirestoreException.Code.PERMISSION_DENIED) is CloudRefusedException)
        assertTrue(firestoreFailure(FirebaseFirestoreException.Code.UNAVAILABLE) is IOException)
    }
}
