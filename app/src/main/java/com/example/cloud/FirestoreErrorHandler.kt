package com.example.cloud

import android.util.Log
import com.google.firebase.firestore.FirebaseFirestoreException

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write"),
}

/** Logs what failed and why, but never whose data it was: a message could name the user or a document. */
fun handleFirestoreError(exception: Throwable, operationType: OperationType) {
    val firestore = generateSequence(exception) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
    Log.e("FirestoreError", "${operationType.value} failed: ${firestore?.code ?: exception.javaClass.simpleName}")
}
