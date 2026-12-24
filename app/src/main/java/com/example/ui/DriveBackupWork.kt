package com.example.ui

import android.app.PendingIntent
import android.util.Log
import com.example.data.UnreadablePdfException
import com.example.drive.DriveChecksumException
import com.example.drive.DriveNoSpaceException
import com.example.drive.DriveProblem
import com.example.drive.driveProblem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What is being done for the user. A backup itself runs in WorkManager. */
enum class DriveActivity { ENABLING, OPENING, RESTORING }

/** Something to tell the user once. The screen puts it into words. */
enum class DriveMessage {
    DECLINED, RESTORE_NEEDS_PERMISSION, NEVER_BACKED_UP, OFFLINE, WIFI_NEEDED, NO_SPACE, DAMAGED, SOME_NOT_RESTORED, FAILED
}

data class DriveRestoreProgress(val restored: Int, val total: Int)

/** What outlives the screen, and the app lock that Google's consent screen may set off. */
class DriveBackupWork(val scope: CoroutineScope) {
    data class Status(
        val activity: DriveActivity? = null,
        val message: DriveMessage? = null,
        val progress: DriveRestoreProgress? = null,
        /** Google's screen, to be opened. */
        val consent: PendingIntent? = null,
        /** That screen is open, or about to be. */
        val waitingForUser: Boolean = false,
        /** A document that is ready to be read. */
        val openDocument: Long? = null
    )

    val status = MutableStateFlow(Status())
    @Volatile
    private var job: Job? = null

    @Volatile
    private var answer: CompletableDeferred<Boolean>? = null

    fun show(message: DriveMessage?) = status.update { it.copy(message = message) }

    fun restored(restored: Int, total: Int) = status.update {
        if (it.activity == DriveActivity.RESTORING) it.copy(progress = DriveRestoreProgress(restored, total)) else it
    }

    fun open(documentId: Long) = status.update { it.copy(openDocument = documentId) }

    /** The document to open, once. */
    fun takeOpenDocument(): Long? = status.value.openDocument.also { status.update { it.copy(openDocument = null) } }

    /** The screen to open, once. */
    fun takeConsent(): PendingIntent? = status.value.consent.also { status.update { it.copy(consent = null) } }

    /** Opens Google's screen and returns whether the user agreed. */
    suspend fun askConsent(screen: PendingIntent): Boolean {
        val pending = CompletableDeferred<Boolean>()
        answer = pending
        status.update { it.copy(consent = screen, waitingForUser = true) }
        try {
            return pending.await()
        } finally {
            // Unless another question took its place.
            if (answer === pending) status.update { it.copy(consent = null, waitingForUser = false) }
        }
    }

    fun consentAnswered(agreed: Boolean) {
        answer?.complete(agreed)
    }

    /**
     * Runs [work] unless something else is in progress. A question that the user never answered, because
     * the app was closed for example, is given up for it. Call on the main thread.
     */
    fun run(activity: DriveActivity, work: suspend () -> Unit) {
        val before = status.value
        if (before.activity != null && !before.waitingForUser) return
        job?.cancel()
        status.value = Status(activity = activity)
        lateinit var mine: Job
        mine = scope.launch(start = CoroutineStart.LAZY) {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The message could name a document.
                Log.w("DriveBackupWork", "Failed: ${e.javaClass.simpleName}")
                show(e.driveMessage())
            } finally {
                if (job === mine) status.update { it.copy(activity = null, progress = null) }
            }
        }
        job = mine
        mine.start()
    }

    /** The user signed out: nothing of this may reach the next one. */
    fun stop() {
        job?.cancel()
        job = null
        answer = null
        status.value = Status()
    }

    companion object {
        /** The one of the app. */
        val shared = DriveBackupWork(CoroutineScope(SupervisorJob() + Dispatchers.Default))
    }
}

internal fun Throwable.driveMessage() = when {
    this is DriveNoSpaceException -> DriveMessage.NO_SPACE
    this is DriveChecksumException || this is UnreadablePdfException -> DriveMessage.DAMAGED
    driveProblem() == DriveProblem.NEEDS_PERMISSION -> DriveMessage.RESTORE_NEEDS_PERMISSION
    driveProblem() == DriveProblem.OFFLINE -> DriveMessage.OFFLINE
    else -> DriveMessage.FAILED
}
