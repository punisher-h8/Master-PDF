package com.example.drive

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

/** The signed-in user, whose Drive holds the backups. */
data class DriveAccount(val uid: String, val email: String) {
    // Neither may end up in a log or a crash report.
    override fun toString() = "DriveAccount(<redacted>)"
}

/** Who is signed in right now. */
object DriveSession {
    @Volatile
    internal var source: () -> DriveAccount? = ::firebaseAccount

    fun current(): DriveAccount? = source()

    internal fun firebaseAccount(): DriveAccount? = try {
        Firebase.auth.currentUser?.let { DriveAccount(it.uid, it.email.orEmpty()) }
    } catch (e: IllegalStateException) {
        Log.w("DriveSession", "Firebase is not set up")
        null
    }
}
