package com.example.drive

import android.app.PendingIntent
import java.io.IOException

/** Drive answered, or was not asked, and the reason is known. Any other IOException is the network. */
sealed class DriveException(message: String) : IOException(message)

/** The user has to agree (again). [consent] opens Google's screen for that, if it is at hand. */
class DrivePermissionException(val consent: PendingIntent? = null) : DriveException("Permission needed")

/** The Google account the user is signed in with is not on this phone, or cannot be used on it. */
class DriveAccountMissingException : DriveException("No Google account")

/** Drive no longer accepts this token. */
internal class DriveUnauthorizedException : DriveException("Unauthorized")

/** The user this was for is no longer the one who is signed in. */
class DriveSignedOutException : DriveException("Signed out")

class DriveFullException : DriveException("Drive is full")

/** Drive is overloaded, or was asked too often. */
class DriveTransientException(val code: Int) : DriveException("HTTP $code")

class DriveNotFoundException : DriveException("Not found")

/** Trying the same again would not help. */
class DriveRejectedException(detail: String) : DriveException("Rejected: $detail")

/** What arrived is not what was sent. */
class DriveChecksumException : DriveException("Checksum mismatch")

/** The file on the phone changed or went away while it was being read. */
class DriveLocalFileException : DriveException("Local file not readable")

/** The file was replaced since it was read: what is known about it is of the old one. */
class DriveFileChangedException : DriveException("Local file changed")

/** The phone has no room for the file. */
class DriveNoSpaceException : DriveException("No space on the phone")

/** Whether waiting may help: the network, a server error or a rate limit. */
fun Throwable.isTransient() = this is DriveTransientException || (this is IOException && this !is DriveException)
