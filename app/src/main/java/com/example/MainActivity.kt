package com.example

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.ai.configureAppCheck
import com.example.data.AppPreferencesRepository
import com.example.data.FolioDatabase
import com.example.data.PdfRepository
import com.example.sync.PcChangeWaiter
import com.example.sync.PcSyncScheduler
import com.example.ui.MasterPdfRoot
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.launch

// FragmentActivity (not plain ComponentActivity) is required to host a BiometricPrompt
// for the app-lock feature; it still supports Compose's setContent like any ComponentActivity.
class MainActivity : FragmentActivity() {

    private var incomingPdfUri by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        PDFBoxResourceLoader.init(applicationContext)
        enableEdgeToEdge()

        extractPdfIntentUri(intent)?.let { incomingPdfUri = it }

        val database = FolioDatabase.getInstance(applicationContext)
        val pdfRepository = PdfRepository(applicationContext, database.pdfDao())
        val preferencesRepository = AppPreferencesRepository(applicationContext)

        // New files on the linked PC arrive at once, while the app is in the foreground only.
        val waiter = PcChangeWaiter.shared(applicationContext)
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { waiter.run() } }

        setContent {
            MasterPdfRoot(
                pdfRepository = pdfRepository,
                preferencesRepository = preferencesRepository,
                incomingPdfUri = incomingPdfUri,
                onIncomingUriHandled = { incomingPdfUri = null }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        PcSyncScheduler.requestSoon(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractPdfIntentUri(intent)?.let { incomingPdfUri = it }
    }

    private fun extractPdfIntentUri(intent: Intent?): Uri? {
        return when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            // "Share" a PDF into this app from another app's share sheet.
            Intent.ACTION_SEND -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
                }
            }
            else -> null
        }
    }
}
