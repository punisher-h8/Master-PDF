package com.example.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.data.AppLanguage
import com.example.data.AppearanceSettings
import com.example.data.PageSizePreset
import com.example.ui.screens.ScanFinishSheet
import com.example.ui.theme.MasterPdfTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w640dp-h280dp-land")
class ScanFinishSheetTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun onAShortScreen_theButtonsCanBeScrolledTo() {
        var saved = 0
        compose.setContent {
            MasterPdfTheme(settings = AppearanceSettings(language = AppLanguage.AR)) {
                ScanFinishSheet(
                    pageCount = 1, initialTitle = "scan", initialPageSize = PageSizePreset.A4, isBusy = false,
                    onSaveToLibrary = { _, _ -> saved++ }, onSaveToGallery = {}, onShare = { _, _, _ -> }, onDismiss = {}
                )
            }
        }
        compose.onNodeWithTag("scan_finish_share").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("scan_finish_save_library").performScrollTo().performClick()
        assertEquals(1, saved)
    }
}
