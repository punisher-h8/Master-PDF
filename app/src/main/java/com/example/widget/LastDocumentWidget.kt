package com.example.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Button
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.text.Text
import com.example.MainActivity
import com.example.R
import com.example.data.FolioDatabase
import com.example.data.PdfRepository

/**
 * Shows the most recently opened document's title and a button to open the app. Reads a plain
 * one-shot snapshot from Room at render time rather than observing a Flow, since a widget's
 * content is only ever (re)composed on add, or the OS's own periodic update (see
 * last_document_widget_info.xml) — there is no always-on collector to keep alive here.
 */
class LastDocumentWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val repository = PdfRepository(context, FolioDatabase.getInstance(context).pdfDao())
        val mostRecentTitle = repository.getMostRecentlyOpenedDocument()?.title
        val appName = context.getString(R.string.app_name)
        val subtitle = mostRecentTitle ?: context.getString(R.string.widget_no_documents)
        val openLabel = context.getString(R.string.widget_open_button)
        val openIntent = Intent(context, MainActivity::class.java)

        provideContent {
            WidgetContent(appName = appName, subtitle = subtitle, openLabel = openLabel, openIntent = openIntent)
        }
    }

    @Composable
    private fun WidgetContent(appName: String, subtitle: String, openLabel: String, openIntent: Intent) {
        Column(
            modifier = GlanceModifier.fillMaxSize().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalAlignment = Alignment.Start
        ) {
            Text(text = appName)
            Text(text = subtitle)
            Button(
                text = openLabel,
                onClick = actionStartActivity(openIntent)
            )
        }
    }
}

class LastDocumentWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = LastDocumentWidget()
}
