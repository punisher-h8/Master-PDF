package com.example.ui.i18n

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import com.example.data.AppLanguage
import com.example.data.AppStylePalette
import com.example.data.ImageFitMode
import com.example.data.LibraryFilter
import com.example.data.PaperStyle
import com.example.data.PdfSourceType
import com.example.data.ReadingMode
import com.example.data.ScanFilterMode
import com.example.data.ThemeMode

@Immutable
sealed interface AppStrings {
    val appName: String
    val tagline: String
    val navLibrary: String
    val navStudio: String
    val navCamera: String
    val navScanner: String
    val navBookmarks: String
    val navProfile: String

    // Link to computer
    // PDF backup to Google Drive
    val driveBackupSwitch: String
    val driveBackupHint: String
    val driveNoBackupYet: String
    val driveBackingUp: String
    val driveBackUpNow: String
    val driveNeedsPermission: String
    val driveGrantPermission: String
    val driveFull: String
    val driveNoWifi: String
    val driveUnreachable: String
    val driveSomeFailed: String
    val driveDeclined: String
    val driveNeverBackedUp: String
    val driveRestoreAll: String
    val driveRestoring: String
    val driveRestoreNeedsPermission: String
    val driveConnectionNeeded: String
    val driveRestoreNeedsWifi: String
    val driveNoSpace: String
    val driveDamaged: String
    val driveSomeNotRestored: String
    val driveFailed: String
    val driveRestoreFromDrive: String
    val driveAccountMissing: String
    val driveRestoreAccountMissing: String
    val driveNothingToRestore: String
    fun driveNotOnPhone(count: Int): String
    fun driveConflicts(count: Int): String
    fun driveGone(count: Int): String
    val driveConflictHint: String
    fun driveNotLinked(count: Int): String
    fun driveForeign(count: Int): String
    val driveBadge: String
    val cloudInfoSynced: String
    val cloudInfoOnlyHint: String
    fun driveBackedUp(done: Int, total: Int): String
    fun driveLastBackup(time: String): String
    fun driveWaiting(count: Int): String
    fun driveTooLarge(count: Int): String
    fun driveRestored(restored: Int, total: Int): String

    val pcLinkTitle: String
    val pcLinkIntro: String
    val pcLinkScan: String
    val pcLinkInvalidCode: String
    val pcLinkFailed: String
    val pcLinkReachable: String
    val pcLinkUnreachable: String
    val pcLinkSyncNow: String
    val pcLinkEnabled: String
    val pcLinkSendPrevious: String
    val pcLinkSendPreviousHint: String
    val pcLinkUnlink: String
    val pcLinkRelink: String
    val pcLinkWifiOnly: String
    val pcLinkNeverSynced: String
    val pcLinkLinking: String
    val pcLinkSyncing: String
    val pcLinkScannerUnavailable: String
    val pcLinkNotLinked: String
    val pcLinkCodeExpired: String
    fun pcLinkProgress(sent: Int, total: Int): String
    fun pcLinkLinkedTo(name: String): String
    fun pcLinkLastSync(time: String): String
    fun pcLinkPending(count: Int): String
    fun pcLinkSkipped(count: Int): String
    fun pcLinkUnlinkConfirm(name: String): String
    val pcLinkAddressLabel: String
    val pcLinkAddressHint: String
    val pcLinkAddressConnect: String
    val pcLinkAddressEnter: String
    val pcLinkAddressInvalid: String
    val pcLinkAddressOtherDevice: String
    val pcLinkAddressNoAnswer: String
    val pcLinkAddressSaved: String
    val pcLinkConnecting: String

    // Auth
    val authTitle: String
    val authSubtitle: String
    val authFeatureSync: String
    val authFeatureScan: String
    val authFeatureEdit: String
    val signInWithGoogle: String
    val continueWithoutSignIn: String
    val signOut: String
    val signedInAs: String
    val guestModeTitle: String
    val guestModeSubtitle: String
    val localOnlyBadge: String
    val cloudOptionalHint: String
    val optionalSignInAction: String
    val cloudSynced: String
    val cloudProjectsTitle: String
    val cloudProjectsSubtitle: String
    val restoreProject: String
    val editDraft: String
    val syncedProjectsCount: String

    // Common actions
    val openPdf: String
    val createPdf: String
    val scanDocument: String
    val share: String
    val saveCopy: String
    val printAction: String
    val digitalSignatureAction: String
    val digitalSignatureDisclaimer: String
    val signerNameLabel: String
    val signatureReasonLabel: String
    val ocrAction: String
    val exportToWordAction: String
    val rename: String
    val delete: String
    val favorite: String
    val cancel: String
    val save: String
    val back: String
    val undoAction: String
    val redoAction: String
    val done: String
    val searchDocuments: String
    val clearSearch: String
    val switchLayout: String
    val moreOptions: String
    val importFromDevice: String
    val applyChanges: String

    // Library
    val heroTitle: String
    val heroSubtitle: String
    val foliosLabel: String
    val pagesLabel: String
    val emptyLibraryTitle: String
    val emptyLibrarySubtitle: String
    val removePdfTitle: String
    val removePdfMessage: String
    val renameDocTitle: String
    val docTitleLabel: String
    val openedLabel: String
    val onPageLabel: String

    // Studio & Tools
    val studioTitle: String
    val studioSubtitle: String
    val sectionScanConvert: String
    val sectionEditModify: String
    val sectionCreateBind: String
    val toolScannerTitle: String
    val toolScannerDesc: String
    val toolWriteTitle: String
    val toolWriteDesc: String
    val toolOrganizeTitle: String
    val toolOrganizeDesc: String
    val toolWatermarkTitle: String
    val toolWatermarkDesc: String
    val toolPdfToImagesTitle: String
    val toolPdfToImagesDesc: String
    val toolMergeTitle: String
    val toolMergeDesc: String
    val toolWordToPdfTitle: String
    val toolWordToPdfDesc: String
    val toolSplitTitle: String
    val toolSplitDesc: String
    val toolNUpTitle: String
    val toolNUpDesc: String
    val nUpTitle: String
    val nUpPagesPerSheetLabel: String
    val nUpGenerateBtn: String
    val toolImagesTitle: String
    val toolImagesDesc: String
    val importDeviceTitle: String
    val importDeviceDesc: String
    val reminderMenuItem: String
    val reminderDialogTitle: String
    val reminderNoneSet: String
    val reminderPickTimeBtn: String
    val reminderClearBtn: String
    val toolCompareTitle: String
    val toolCompareDesc: String
    val compareDocALabel: String
    val compareDocBLabel: String
    val compareConfirmBtn: String
    val compareNewComparisonBtn: String
    val compareAddedLabel: String
    val compareRemovedLabel: String
    val compareNoDifferencesMessage: String

    // Scanner
    val scannerTitle: String
    val scannerCameraBtn: String
    val scannerGalleryBtn: String
    val scannerFilterLabel: String
    val scannerRotate: String
    val scanCompareHold: String
    val scanCompareToggleAction: String
    val scanCompareOriginal: String
    val scanCompareStateOriginal: String
    val scanCompareStateProcessed: String
    val scannerCompileBtn: String
    val scannerEmptyHint: String
    val scannerCameraDenied: String
    val scannerPagesCount: String

    // Page Organizer / Editor
    val organizerTitle: String
    val organizerSubtitle: String
    val organizerSaveBtn: String
    val organizerSelectDoc: String
    val organizerRotatePage: String
    val organizerRemovePage: String
    val organizerCropPage: String
    val cropMarginsTitle: String
    val cropLeftLabel: String
    val cropTopLabel: String
    val cropRightLabel: String
    val cropBottomLabel: String
    val organizerPagesRemaining: String

    // Watermark
    val watermarkTitle: String
    val watermarkTextLabel: String
    val watermarkPlaceholder: String
    val watermarkOpacity: String
    val watermarkColor: String
    val watermarkApplyBtn: String

    // PDF to Images
    val pdfToImagesTitle: String
    val pdfToImagesFormat: String
    val pdfToImagesExportBtn: String
    val pdfToImagesSuccess: String

    // Composer / Merge / Split
    val authorSubtitleLabel: String
    val paperStyleLabel: String
    val pageDimensionsLabel: String
    val docContentLabel: String
    val docContentPlaceholder: String
    val wordsLabel: String
    val mergeSelectHint: String
    val mergeBtn: String
    val splitRangeLabel: String
    val fromPage: String
    val toPage: String
    val extractBtn: String
    val sourceDocument: String
    val newPdfTitle: String
    val selectPhotosGallery: String
    val addMorePhotos: String
    val bindPdf: String

    // Bookmarks
    val bookmarksTitle: String
    val bookmarksSubtitle: String
    val bookmarksEmptyTitle: String
    val bookmarksEmptySubtitle: String
    val bookmarkPageTitle: String
    val editBookmarkTitle: String
    val bookmarkLabelField: String
    val bookmarkNoteField: String

    // Reader
    val readerPages: String
    val readerMarkup: String
    val readerMark: String
    val readerJumpToPage: String
    val readerExportAnnotated: String
    val readerUndo: String
    val readerClearPage: String
    val readerOpening: String
    val readerDrawingOnPage: String

    // Settings / Themes
    val settingsTitle: String
    val settingsSubtitle: String
    val languageSection: String
    val themeModeSection: String
    val stylePaletteSection: String
    val accountSection: String
    val languageArabic: String
    val languageEnglish: String

    // Gemini AI Assistant
    val sectionGeminiAi: String
    val aiAssistantTitle: String
    val aiAssistantSubtitle: String
    val toolAiAssistantTitle: String
    val toolAiAssistantDesc: String
    val aiSelectDocument: String
    val aiActionSummarize: String
    val aiActionTranslate: String
    val aiActionExtractText: String
    val aiActionKeyPoints: String
    val aiProviderSettingsTitle: String
    val aiProviderSettingsSubtitle: String
    val aiProviderGemini: String
    val aiProviderChatGpt: String
    val aiOpenAiKeyLabel: String
    val aiOpenAiKeyHint: String
    val aiGeminiKeyLabel: String
    val aiGeminiKeyHint: String
    val aiInputPlaceholder: String
    val aiSend: String
    val aiThinking: String
    val aiClearChat: String
    val aiSaveAsPdf: String
    val aiAskAction: String
    val aiComposerCardTitle: String
    val aiComposerPlaceholder: String
    val aiComposerGenerate: String

    // E-Signature & Stamp
    val toolSignatureTitle: String
    val toolSignatureDesc: String
    val signaturePadHint: String
    val signatureSaveBtn: String
    val signatureSavedList: String
    val signatureClear: String
    val signatureNameLabel: String
    val signatureTextStampLabel: String
    val signatureIncludeDate: String
    val signatureAllPages: String
    val signatureSizeLabel: String
    val signaturePlacementHint: String
    val signatureApplyBtn: String

    // Batch Tools
    val toolBatchTitle: String
    val toolBatchDesc: String
    val batchSelectAll: String
    val batchRunBtn: String
    val batchResultMessage: String
    val batchTagOp: String
    val batchRenameOp: String
    val batchTagInputLabel: String
    val batchRenameFindLabel: String
    val batchRenameReplaceLabel: String

    // Fill PDF Form
    val toolFormFillTitle: String
    val toolFormFillDesc: String
    val formFillNoFieldsMessage: String
    val formFillSaveBtn: String

    // Compress & Password Lock
    val toolCompressProtectTitle: String
    val toolCompressProtectDesc: String
    val compressTab: String
    val protectTab: String
    val compressQualityLabel: String
    val compressHigh: String
    val compressBalanced: String
    val compressSmall: String
    val compressBtn: String
    val compressSavingsLabel: String
    val protectPasswordLabel: String
    val protectConfirmLabel: String
    val protectPasswordMismatch: String
    val protectPasswordShort: String
    val protectApplyBtn: String
    val protectUnlockTitle: String
    val protectUnlockHint: String
    val protectUnlockBtn: String
    val protectWrongPassword: String
    val protectRemoveLock: String
    val protectLockedBadge: String

    // Folders & Tags
    val foldersAllLabel: String
    val folderNewBtn: String
    val folderParentLabel: String
    val folderNoParentOption: String
    val folderCreateTitle: String
    val folderNameLabel: String
    val folderColorLabel: String
    val folderMoveMenu: String
    val folderNoneLabel: String
    val tagsFieldLabel: String
    val tagsFieldHint: String
    val folderDeleteTitle: String

    // Read Aloud (TTS)
    val readAloudAction: String
    val readAloudPlaying: String
    val readAloudPreparing: String
    val readAloudStop: String
    val readAloudSpeed: String
    val readAloudUnavailable: String

    // Gemini Study Studio (Flashcards & Quiz)
    val toolStudyStudioTitle: String
    val toolStudyStudioDesc: String
    val studyFlashcardsTab: String
    val studyQuizTab: String
    val studyGenerateFlashcards: String
    val studyGenerateQuiz: String
    val studyTapToFlip: String
    val studyFrontLabel: String
    val studyBackLabel: String
    val studyMasteredLabel: String
    val studyMarkMastered: String
    val studyScoreLabel: String
    val studyRetakeQuiz: String
    val studySaveGuidePdf: String
    val studyGeneratingHint: String

    // Interactive Effects & Sound Settings
    val effectsSectionTitle: String
    val clickSoundsTitle: String
    val clickSoundsSubtitle: String
    val hapticTouchTitle: String
    val hapticTouchSubtitle: String
    val tapEffectsTitle: String
    val tapEffectsSubtitle: String

    // Biometric App Lock
    val securitySectionTitle: String
    val biometricLockTitle: String
    val biometricLockSubtitle: String
    val biometricUnavailableMessage: String
    val biometricPromptTitle: String
    val biometricPromptSubtitle: String
    val unlockBtn: String

    val studioSpotlightBadge: String
    val studioSpotlightTitle: String
    val studioSpotlightSubtitle: String

    // Developer Copyright
    val developedByLabel: String
    val allRightsReservedLabel: String
    val universityNameLabel: String

    // Font Size Control
    val fontSizeSection: String
    val fontSizeSmall: String
    val fontSizeNormal: String
    val fontSizeLarge: String
    val fontSizeExtraLarge: String
    val fontSizeReset: String
    val fontSizePreviewTitle: String
    val fontSizePreviewBody: String
    val fontDecreaseDesc: String
    val fontIncreaseDesc: String

    // Quick Camera Tab
    val cameraTitle: String
    val cameraSubtitle: String
    val cameraModeDoc: String
    val cameraModeCard: String
    val cameraModePhoto: String
    val cameraShutterBtn: String
    val cameraCaptureAnother: String
    val cameraSavePdfNow: String
    val cameraOpenScanner: String
    val cameraCapturedLabel: String
    val cameraReadyHint: String

    // Upgraded Tools Hub
    val toolsSearchPlaceholder: String
    val toolsCategoryAll: String
    val toolsCategoryAi: String
    val toolsCategoryScan: String
    val toolsCategoryEdit: String
    val toolsCategoryCreate: String
    val toolsQuickGridTitle: String
    val toolsNoResults: String
    val toolsBookmarksQuick: String

    fun filterLabel(filter: LibraryFilter): String = when (this) {
        ArabicStrings -> when (filter) {
            LibraryFilter.ALL -> "الكل"
            LibraryFilter.FAVORITES -> "المفضلة"
            LibraryFilter.CREATED -> "مشاريعي"
            LibraryFilter.IMPORTED -> "مستوردة"
        }
        EnglishStrings -> filter.label
    }

    fun sourceLabel(type: PdfSourceType): String = when (this) {
        ArabicStrings -> when (type) {
            PdfSourceType.IMPORTED -> "مستورد"
            PdfSourceType.CREATED -> "مُنشأ"
            PdfSourceType.SCANNED -> "ماسح ضوئي"
            PdfSourceType.IMAGES -> "صور"
            PdfSourceType.MERGED -> "مدمج"
            PdfSourceType.EXTRACTED -> "مستخرج"
            PdfSourceType.EDITED -> "معدّل"
            PdfSourceType.WATERMARKED -> "علامة مائية"
            PdfSourceType.GUIDE -> "دليل"
            PdfSourceType.N_UP -> "تخطيط صفحات"
        }
        EnglishStrings -> type.label
    }

    fun themeModeLabel(mode: ThemeMode): String = when (this) {
        ArabicStrings -> when (mode) {
            ThemeMode.SYSTEM -> "تلقائي"
            ThemeMode.LIGHT -> "نهاري"
            ThemeMode.DARK -> "ليلي"
        }
        EnglishStrings -> when (mode) {
            ThemeMode.SYSTEM -> "System"
            ThemeMode.LIGHT -> "Light"
            ThemeMode.DARK -> "Dark"
        }
    }

    fun stylePaletteLabel(palette: AppStylePalette): String = when (this) {
        ArabicStrings -> when (palette) {
            AppStylePalette.CRIMSON_EDITORIAL -> "الأحمر التحريري"
            AppStylePalette.ROYAL_INDIGO -> "النيلي الملكي"
            AppStylePalette.EMERALD_ATELIER -> "الزمردي الأنيق"
            AppStylePalette.OBSIDIAN_GOLD -> "الذهبي الفاخر"
        }
        EnglishStrings -> when (palette) {
            AppStylePalette.CRIMSON_EDITORIAL -> "Crimson Editorial"
            AppStylePalette.ROYAL_INDIGO -> "Royal Indigo"
            AppStylePalette.EMERALD_ATELIER -> "Emerald Atelier"
            AppStylePalette.OBSIDIAN_GOLD -> "Obsidian Gold"
        }
    }

    fun readingModeLabel(mode: ReadingMode): String = when (this) {
        ArabicStrings -> when (mode) {
            ReadingMode.DAYLIGHT -> "نهاري"
            ReadingMode.SEPIA -> "ورقي"
            ReadingMode.NIGHT_INK -> "ليلي"
        }
        EnglishStrings -> mode.label
    }

    fun scanFilterLabel(mode: ScanFilterMode): String = when (this) {
        ArabicStrings -> when (mode) {
            ScanFilterMode.MAGIC_SCAN -> "مسح ذكي"
            ScanFilterMode.BLACK_WHITE -> "أبيض وأسود"
            ScanFilterMode.GRAYSCALE -> "رمادي"
            ScanFilterMode.WARM_ARCHIVE -> "ورقي دافئ"
            ScanFilterMode.ORIGINAL -> "أصلي"
            ScanFilterMode.SHADOW_REMOVAL -> "إزالة الظل"
            ScanFilterMode.AUTO_ENHANCE -> "تحسين تلقائي"
            ScanFilterMode.CLEAN -> "نظيف"
            ScanFilterMode.CLEAN_GRAY -> "نظيف رمادي"
            ScanFilterMode.NATURAL -> "طبيعي"
        }
        EnglishStrings -> when (mode) {
            ScanFilterMode.MAGIC_SCAN -> mode.label
            ScanFilterMode.BLACK_WHITE -> mode.label
            ScanFilterMode.GRAYSCALE -> mode.label
            ScanFilterMode.WARM_ARCHIVE -> mode.label
            ScanFilterMode.ORIGINAL -> mode.label
            ScanFilterMode.SHADOW_REMOVAL -> mode.label
            ScanFilterMode.AUTO_ENHANCE -> mode.label
            ScanFilterMode.CLEAN -> "Clean"
            ScanFilterMode.CLEAN_GRAY -> mode.label
            ScanFilterMode.NATURAL -> mode.label
        }
    }

    fun scanIntensityLabel(): String = when (this) {
        ArabicStrings -> "شدة الفلتر"
        EnglishStrings -> "Filter strength"
    }

    fun scanSharpenLabel(): String = when (this) {
        ArabicStrings -> "وضوح النص"
        EnglishStrings -> "Text sharpness"
    }

    fun scanSharpenDisabledHint(): String = when (this) {
        ArabicStrings -> "لا يؤثر في الأبيض والأسود"
        EnglishStrings -> "Has no effect in Black and White"
    }

    fun scanApplyToAll(): String = when (this) {
        ArabicStrings -> "تطبيق على كل الصفحات"
        EnglishStrings -> "Apply to all pages"
    }

    fun scanAppliedToAll(): String = when (this) {
        ArabicStrings -> "تم التطبيق على كل الصفحات"
        EnglishStrings -> "Applied to all pages"
    }

    fun scanCropReview(): String = when (this) {
        ArabicStrings -> "لم نتأكد من حواف الورقة. راجع القص"
        EnglishStrings -> "Page edges not found. Check the crop"
    }

    fun scanRetake(): String = when (this) {
        ArabicStrings -> "إعادة تصوير"
        EnglishStrings -> "Retake"
    }

    fun scanCaptureFailed(): String = when (this) {
        ArabicStrings -> "تعذّر التقاط الصورة"
        EnglishStrings -> "Could not take the photo"
    }

    fun scanAllPages(): String = when (this) {
        ArabicStrings -> "كل الصفحات"
        EnglishStrings -> "All pages"
    }

    fun scanSelectPages(): String = when (this) {
        ArabicStrings -> "تحديد"
        EnglishStrings -> "Select"
    }

    fun scanCloseGrid(): String = when (this) {
        ArabicStrings -> "إغلاق"
        EnglishStrings -> "Close"
    }

    fun scanSelectedCount(count: Int): String = when (this) {
        ArabicStrings -> "المحدد: $count"
        EnglishStrings -> "$count selected"
    }

    fun scanMoveEarlier(): String = when (this) {
        ArabicStrings -> "نقل إلى موضع أسبق"
        EnglishStrings -> "Move earlier"
    }

    fun scanMoveLater(): String = when (this) {
        ArabicStrings -> "نقل إلى موضع لاحق"
        EnglishStrings -> "Move later"
    }

    fun scanPagesDeleted(count: Int): String = when (this) {
        ArabicStrings -> when {
            count == 1 -> "تم حذف صفحة واحدة"
            count == 2 -> "تم حذف صفحتين"
            count in 3..10 -> "تم حذف $count صفحات"
            else -> "تم حذف $count صفحة"
        }
        EnglishStrings -> if (count == 1) "1 page deleted" else "$count pages deleted"
    }

    fun scanCropBtn(): String = when (this) {
        ArabicStrings -> "قص"
        EnglishStrings -> "Crop"
    }

    fun scanCropHint(): String = when (this) {
        ArabicStrings -> "اسحب الزوايا الأربع إلى حواف الورقة"
        EnglishStrings -> "Drag the four corners to the edges of the page"
    }

    fun scanCropAuto(): String = when (this) {
        ArabicStrings -> "تلقائي"
        EnglishStrings -> "Auto"
    }

    fun scanCropReset(): String = when (this) {
        ArabicStrings -> "إعادة الضبط"
        EnglishStrings -> "Reset"
    }

    fun scanCropApply(): String = when (this) {
        ArabicStrings -> "تطبيق"
        EnglishStrings -> "Apply"
    }

    fun scanCropTopLeft(): String = when (this) {
        ArabicStrings -> "الزاوية العلوية اليسرى"
        EnglishStrings -> "Top left corner"
    }

    fun scanCropTopRight(): String = when (this) {
        ArabicStrings -> "الزاوية العلوية اليمنى"
        EnglishStrings -> "Top right corner"
    }

    fun scanCropBottomRight(): String = when (this) {
        ArabicStrings -> "الزاوية السفلية اليمنى"
        EnglishStrings -> "Bottom right corner"
    }

    fun scanCropBottomLeft(): String = when (this) {
        ArabicStrings -> "الزاوية السفلية اليسرى"
        EnglishStrings -> "Bottom left corner"
    }

    fun scanCropUnreadable(): String = when (this) {
        ArabicStrings -> "تعذّر فتح هذه الصورة"
        EnglishStrings -> "This image could not be opened"
    }

    fun scanFinishTitle(): String = when (this) {
        ArabicStrings -> "إنهاء المسح"
        EnglishStrings -> "Finish scan"
    }

    fun scanDoneBtn(pageCount: Int): String = when (this) {
        ArabicStrings -> "تم ($pageCount)"
        EnglishStrings -> "Done ($pageCount)"
    }

    fun scanFormatPdf(): String = when (this) {
        ArabicStrings -> "ملف PDF"
        EnglishStrings -> "PDF"
    }

    fun scanFormatImages(): String = when (this) {
        ArabicStrings -> "صور"
        EnglishStrings -> "Images"
    }

    fun scanSaveToLibrary(): String = when (this) {
        ArabicStrings -> "حفظ في المكتبة"
        EnglishStrings -> "Save to library"
    }

    fun scanSaveToGallery(): String = when (this) {
        ArabicStrings -> "حفظ في المعرض"
        EnglishStrings -> "Save to gallery"
    }

    fun scanShareBtn(): String = when (this) {
        ArabicStrings -> "مشاركة"
        EnglishStrings -> "Share"
    }

    fun scanGallerySaved(count: Int): String = when (this) {
        ArabicStrings -> when {
            count == 1 -> "تم حفظ صورة واحدة في Pictures/Master PDF"
            count == 2 -> "تم حفظ صورتين في Pictures/Master PDF"
            count in 3..10 -> "تم حفظ $count صور في Pictures/Master PDF"
            else -> "تم حفظ $count صورة في Pictures/Master PDF"
        }
        EnglishStrings ->
            if (count == 1) "1 image saved to Pictures/Master PDF"
            else "$count images saved to Pictures/Master PDF"
    }

    fun scanShareFailed(): String = when (this) {
        ArabicStrings -> "تعذر تجهيز المسح للمشاركة"
        EnglishStrings -> "Could not prepare the scan for sharing"
    }

    fun scanNothingToExport(): String = when (this) {
        ArabicStrings -> "لا توجد صفحات قابلة للقراءة للتصدير"
        EnglishStrings -> "No readable pages to export"
    }

    fun paperStyleLabel(style: PaperStyle): String = when (this) {
        ArabicStrings -> when (style) {
            PaperStyle.EDITORIAL_CLASSIC -> "كلاسيكي فاخر"
            PaperStyle.CLEAN_MODERN -> "عصري نظيف"
            PaperStyle.WARM_IVORY -> "عاجي دافئ"
            PaperStyle.GRID_NOTES -> "شبكة ملاحظات"
        }
        EnglishStrings -> style.label
    }

    fun imageFitLabel(mode: ImageFitMode): String = when (this) {
        ArabicStrings -> when (mode) {
            ImageFitMode.FIT_MARGIN -> "بإطار أنيق"
            ImageFitMode.FULL_BLEED -> "ملء الصفحة"
        }
        EnglishStrings -> mode.label
    }
}

object EnglishStrings : AppStrings {
    override val appName = "Master PDF"
    override val tagline = "Read, scan, edit, convert & sync your PDF workspace"
    override val navLibrary = "Home"
    override val navStudio = "Tools"
    override val navCamera = "Camera"
    override val navScanner = "Scanner"
    override val navBookmarks = "Bookmarks"
    override val navProfile = "Settings"

    override val authTitle = "Welcome to Master PDF"
    override val authSubtitle = "Sign in with Google optionally to keep your edited PDF projects, scans, annotations, and bookmarks backed up and synced across devices."
    override val authFeatureSync = "Cloud-synced projects, edits & reading bookmarks"
    override val authFeatureScan = "Camera & Gallery document scanner with smart filters"
    override val authFeatureEdit = "Full reading, markup, page editing, watermark & conversion"
    override val signInWithGoogle = "Sign in with Google"
    override val continueWithoutSignIn = "Continue without signing in"
    override val signOut = "Sign Out"
    override val signedInAs = "Signed in as"
    override val guestModeTitle = "Guest Mode (Local)"
    override val guestModeSubtitle = "All PDF tools work locally on your device. Sign in with Google anytime to back up and sync your projects."
    override val localOnlyBadge = "Local"
    override val cloudOptionalHint = "Sign-in is optional. Sign in with Google above whenever you want to back up and access your cloud projects across devices."
    override val optionalSignInAction = "Sign In"
    override val cloudSynced = "Synced"
    override val cloudProjectsTitle = "Cloud Synced Projects"
    override val cloudProjectsSubtitle = "Your saved & edited projects linked to your Google account"
    override val restoreProject = "Open PDF file"
    override val editDraft = "Edit Draft"
    override val syncedProjectsCount = "Synced Projects"

    override val openPdf = "Open PDF"
    override val createPdf = "Write PDF"
    override val scanDocument = "Scan"
    override val share = "Share"
    override val saveCopy = "Save Copy"
    override val printAction = "Print"
    override val digitalSignatureAction = "Digital Signature"
    override val digitalSignatureDisclaimer = "Signs with a self-signed identity stored on this device. Viewers will see the document as untampered since signing, but the signer's identity is not verified by a trusted authority."
    override val signerNameLabel = "Signer name"
    override val signatureReasonLabel = "Reason (optional)"
    override val ocrAction = "Scan Text (OCR)"
    override val exportToWordAction = "Export to Word"
    override val rename = "Rename"
    override val delete = "Delete"
    override val favorite = "Favorite"
    override val cancel = "Cancel"
    override val save = "Save"
    override val back = "Back"
    override val undoAction = "Undo"
    override val redoAction = "Redo"
    override val done = "Done"
    override val searchDocuments = "Search title, text & tags…"
    override val clearSearch = "Clear search"
    override val switchLayout = "Switch layout"
    override val moreOptions = "More options"
    override val importFromDevice = "Import PDF"
    override val applyChanges = "Save PDF"

    override val heroTitle = "Master PDF Studio"
    override val heroSubtitle = "Scan papers, read with markup, edit pages, and convert PDFs with cloud sync."
    override val foliosLabel = "FILES"
    override val pagesLabel = "PAGES"
    override val emptyLibraryTitle = "No documents found"
    override val emptyLibrarySubtitle = "Scan a paper with your camera, open a PDF from your device, or write a new document."
    override val removePdfTitle = "Remove PDF?"
    override val removePdfMessage = "Remove this document and its saved bookmarks & annotations from your library?"
    override val renameDocTitle = "Rename Document"
    override val docTitleLabel = "Document Title"
    override val openedLabel = "Opened"
    override val onPageLabel = "Page"

    override val studioTitle = "PDF Tools & Conversion"
    override val studioSubtitle = "Complete toolkit to scan, read, edit, watermark, organize, and convert PDFs."
    override val sectionScanConvert = "SCAN & CONVERT"
    override val sectionEditModify = "EDIT & MODIFY"
    override val sectionCreateBind = "CREATE & BIND"
    override val toolScannerTitle = "Document Scanner"
    override val toolScannerDesc = "Capture via camera or import photos with smart scan filters & auto-contrast."
    override val toolWriteTitle = "Write & Edit to PDF"
    override val toolWriteDesc = "Compose rich multi-page documents and save editable drafts to your account."
    override val toolOrganizeTitle = "Organize & Rotate Pages"
    override val toolOrganizeDesc = "Reorder, rotate 90°, or delete individual pages in any PDF."
    override val toolWatermarkTitle = "Watermark & Stamp"
    override val toolWatermarkDesc = "Stamp custom text watermarks with opacity and color across every page."
    override val toolPdfToImagesTitle = "PDF to Images"
    override val toolPdfToImagesDesc = "Convert PDF pages into crisp PNG or JPEG images saved to your gallery."
    override val toolMergeTitle = "Merge PDFs"
    override val toolMergeDesc = "Combine multiple PDF documents into one ordered file."
    override val toolWordToPdfTitle = "Word to PDF"
    override val toolWordToPdfDesc = "Convert a .docx Word document into a new PDF (text-only)."
    override val toolSplitTitle = "Extract / Split Pages"
    override val toolSplitDesc = "Pull an exact page range out of any PDF into a new standalone file."
    override val toolNUpTitle = "Multi-page Layout"
    override val toolNUpDesc = "Fit 2, 4, 6 or 9 pages onto a single sheet for compact printing."
    override val nUpTitle = "Multi-page Layout"
    override val nUpPagesPerSheetLabel = "Pages per sheet"
    override val nUpGenerateBtn = "Generate"
    override val toolImagesTitle = "Photos to PDF"
    override val toolImagesDesc = "Bind multiple gallery photos into a clean framed or full-bleed PDF."
    override val toolCompareTitle = "Compare PDFs"
    override val toolCompareDesc = "Line up two documents' text and highlight exactly what changed."
    override val compareDocALabel = "Original"
    override val compareDocBLabel = "Revised"
    override val compareConfirmBtn = "Compare"
    override val compareNewComparisonBtn = "New Comparison"
    override val compareAddedLabel = "added"
    override val compareRemovedLabel = "removed"
    override val compareNoDifferencesMessage = "No text differences found between these two documents."
    override val importDeviceTitle = "Open PDF from Device"
    override val importDeviceDesc = "Import any .pdf file safely via Android Files."
    override val reminderMenuItem = "Set Reminder"
    override val reminderDialogTitle = "Document Reminder"
    override val reminderNoneSet = "No reminder set"
    override val reminderPickTimeBtn = "Pick Date & Time"
    override val reminderClearBtn = "Clear Reminder"

    override val scannerTitle = "Document Scanner"
    override val scannerCameraBtn = "Camera Scan"
    override val scannerGalleryBtn = "Import Photos"
    override val scannerFilterLabel = "SCAN ENHANCEMENT"
    override val scannerRotate = "Rotate 90°"
    override val scanCompareHold = "Hold to show the original"
    override val scanCompareToggleAction = "Show or hide the original"
    override val scanCompareOriginal = "Original"
    override val scanCompareStateOriginal = "Showing the original"
    override val scanCompareStateProcessed = "Showing the processed page"
    override val scannerCompileBtn = "Save Scan as PDF"
    override val scannerEmptyHint = "Capture pages with your camera or import photos from gallery to scan and enhance them into a crisp PDF."
    override val scannerCameraDenied = "Camera permission is needed to capture document scans. You can still import photos from gallery."
    override val scannerPagesCount = "SCANNED PAGES"

    override val organizerTitle = "Page Editor & Organizer"
    override val organizerSubtitle = "Reorder, rotate 90°, or delete pages, then save as an edited PDF."
    override val organizerSaveBtn = "Save Edited PDF"
    override val organizerSelectDoc = "Choose PDF to Edit"
    override val organizerRotatePage = "Rotate 90°"
    override val organizerRemovePage = "Remove Page"
    override val organizerCropPage = "Crop Page"
    override val cropMarginsTitle = "Crop margins"
    override val cropLeftLabel = "Left"
    override val cropTopLabel = "Top"
    override val cropRightLabel = "Right"
    override val cropBottomLabel = "Bottom"
    override val organizerPagesRemaining = "PAGES IN EDIT"

    override val watermarkTitle = "Watermark & Stamp"
    override val watermarkTextLabel = "Watermark Text"
    override val watermarkPlaceholder = "e.g. CONFIDENTIAL, DRAFT, APPROVED"
    override val watermarkOpacity = "Opacity"
    override val watermarkColor = "Stamp Color"
    override val watermarkApplyBtn = "Apply Watermark"

    override val pdfToImagesTitle = "Convert PDF to Images"
    override val pdfToImagesFormat = "Image Format"
    override val pdfToImagesExportBtn = "Export to Gallery"
    override val pdfToImagesSuccess = "Saved page images to device gallery"

    override val authorSubtitleLabel = "Author or Subtitle (Optional)"
    override val paperStyleLabel = "PAPER STYLE"
    override val pageDimensionsLabel = "PAGE DIMENSIONS"
    override val docContentLabel = "Document Content"
    override val docContentPlaceholder = "Write or paste your content here. Long text automatically paginates cleanly and syncs to your account."
    override val wordsLabel = "WORDS"
    override val mergeSelectHint = "SELECT 2+ DOCUMENTS IN ORDER"
    override val mergeBtn = "Merge PDFs"
    override val splitRangeLabel = "PAGE RANGE"
    override val fromPage = "From Page"
    override val toPage = "To Page"
    override val extractBtn = "Extract"
    override val sourceDocument = "SOURCE DOCUMENT"
    override val newPdfTitle = "New PDF Title"
    override val selectPhotosGallery = "Select Photos from Gallery"
    override val addMorePhotos = "Add More Photos"
    override val bindPdf = "Bind PDF"

    override val bookmarksTitle = "Bookmarks & Notes"
    override val bookmarksSubtitle = "Cloud-synced reading markers across your PDF library."
    override val bookmarksEmptyTitle = "No bookmarks yet"
    override val bookmarksEmptySubtitle = "Tap the bookmark icon while reading any PDF to save important pages."
    override val bookmarkPageTitle = "Bookmark Page"
    override val editBookmarkTitle = "Edit Bookmark"
    override val bookmarkLabelField = "Bookmark Title"
    override val bookmarkNoteField = "Reading Note (Optional)"

    override val readerPages = "Pages"
    override val readerMarkup = "Markup"
    override val readerMark = "Mark"
    override val readerJumpToPage = "Jump to Page"
    override val readerExportAnnotated = "Save Annotated PDF"
    override val readerUndo = "Undo"
    override val readerClearPage = "Clear Page"
    override val readerOpening = "Opening PDF…"
    override val readerDrawingOnPage = "Drawing on Page"

    override val settingsTitle = "Settings, Appearance & Account"
    override val settingsSubtitle = "Personalize Master PDF appearance, switch Arabic/English, and manage cloud sync."
    override val languageSection = "LANGUAGE / اللغة"
    override val themeModeSection = "APPEARANCE MODE"
    override val stylePaletteSection = "VISUAL STYLE & PALETTE"
    override val accountSection = "GOOGLE ACCOUNT & SYNC"
    override val languageArabic = "العربية"
    override val languageEnglish = "English"

    override val sectionGeminiAi = "GEMINI AI ASSISTANT"
    override val aiAssistantTitle = "Gemini PDF Assistant"
    override val aiAssistantSubtitle = "Summarize, translate, extract text (OCR), and chat with any PDF using Gemini."
    override val toolAiAssistantTitle = "Gemini PDF AI Assistant"
    override val toolAiAssistantDesc = "Summarize, translate AR/EN, extract OCR text, and ask questions about your PDFs."
    override val aiSelectDocument = "SELECT PDF CONTEXT"
    override val aiActionSummarize = "Summarize"
    override val aiActionTranslate = "Translate"
    override val aiActionExtractText = "Extract Text"
    override val aiActionKeyPoints = "Key Points"
    override val aiProviderSettingsTitle = "AI Assistant Settings"
    override val aiProviderSettingsSubtitle = "Gemini works out of the box. ChatGPT needs your own OpenAI API key."
    override val aiProviderGemini = "Gemini"
    override val aiProviderChatGpt = "ChatGPT"
    override val aiOpenAiKeyLabel = "OpenAI API Key"
    override val aiOpenAiKeyHint = "Stored only on this device and sent directly to OpenAI. Get a key at platform.openai.com."
    override val aiGeminiKeyLabel = "Your Gemini API key (optional)"
    override val aiGeminiKeyHint = "Leave empty to use the free shared quota. Add your own key from aistudio.google.com for your own, higher limits. Stored only on this device and sent directly to Google."
    override val aiInputPlaceholder = "Ask Gemini anything about this PDF…"
    override val aiSend = "Send"
    override val aiThinking = "Gemini is analyzing your PDF…"
    override val aiClearChat = "Clear chat"
    override val aiSaveAsPdf = "Save as PDF"
    override val aiAskAction = "Ask Gemini AI"
    override val aiComposerCardTitle = "Draft with Gemini AI"
    override val aiComposerPlaceholder = "Describe the document to write or improve (e.g. project proposal, meeting summary)…"
    override val aiComposerGenerate = "Generate Draft"

    override val toolSignatureTitle = "E-Signature & Text Stamp"
    override val toolSignatureDesc = "Draw & save handwritten signatures, add text or dates, and place them onto any PDF page."
    override val signaturePadHint = "Draw your signature here"
    override val signatureSaveBtn = "Save Signature"
    override val signatureSavedList = "SAVED SIGNATURES"
    override val signatureClear = "Clear"
    override val signatureNameLabel = "Signature Name"
    override val signatureTextStampLabel = "Text Stamp / Label (Optional)"
    override val signatureIncludeDate = "Include today's date"
    override val signatureAllPages = "Apply to all pages"
    override val signatureSizeLabel = "Signature Size"
    override val signaturePlacementHint = "Tap or drag on the page preview to position your signature"
    override val signatureApplyBtn = "Save Signed PDF"

    override val toolBatchTitle = "Batch Tools"
    override val toolBatchDesc = "Compress or watermark several PDFs at once."
    override val batchSelectAll = "Select All"
    override val batchRunBtn = "Run on Selected"
    override val batchResultMessage = "Done: {success} succeeded, {failure} failed"
    override val batchTagOp = "Add Tag"
    override val batchRenameOp = "Rename"
    override val batchTagInputLabel = "Tag to add"
    override val batchRenameFindLabel = "Find in title (optional)"
    override val batchRenameReplaceLabel = "Replace with / append"

    override val toolFormFillTitle = "Fill PDF Form"
    override val toolFormFillDesc = "Fill in text, checkbox and choice fields on a fillable PDF form."
    override val formFillNoFieldsMessage = "This PDF has no fillable form fields."
    override val formFillSaveBtn = "Save Filled PDF"

    override val toolCompressProtectTitle = "Compress & Password Lock"
    override val toolCompressProtectDesc = "Shrink heavy PDFs for easy sharing or encrypt sensitive files with a password."
    override val compressTab = "Compress"
    override val protectTab = "Password Lock"
    override val compressQualityLabel = "COMPRESSION LEVEL"
    override val compressHigh = "High Quality"
    override val compressBalanced = "Balanced"
    override val compressSmall = "Smallest Size"
    override val compressBtn = "Compress PDF"
    override val compressSavingsLabel = "Saved"
    override val protectPasswordLabel = "Set Password"
    override val protectConfirmLabel = "Confirm Password"
    override val protectPasswordMismatch = "Passwords do not match."
    override val protectPasswordShort = "Password must be at least 4 characters."
    override val protectApplyBtn = "Create Locked PDF"
    override val protectUnlockTitle = "Protected PDF"
    override val protectUnlockHint = "Enter the password to unlock and read this document."
    override val protectUnlockBtn = "Unlock"
    override val protectWrongPassword = "Incorrect password. Please try again."
    override val protectRemoveLock = "Remove Lock"
    override val protectLockedBadge = "Locked"

    override val foldersAllLabel = "All Folders"
    override val folderNewBtn = "New Folder"
    override val folderParentLabel = "Parent folder (optional)"
    override val folderNoParentOption = "None"
    override val folderCreateTitle = "Create Folder"
    override val folderNameLabel = "Folder Name"
    override val folderColorLabel = "Folder Color"
    override val folderMoveMenu = "Folder & Tags"
    override val folderNoneLabel = "No Folder"
    override val tagsFieldLabel = "Tags (comma-separated)"
    override val tagsFieldHint = "e.g. work, invoice, urgent"
    override val folderDeleteTitle = "Delete Folder?"

    override val readAloudAction = "Read Aloud"
    override val readAloudPlaying = "Reading aloud…"
    override val readAloudPreparing = "Extracting text for audio…"
    override val readAloudStop = "Stop"
    override val readAloudSpeed = "Speed"
    override val readAloudUnavailable = "Voice engine is not ready on this device."

    override val toolStudyStudioTitle = "Gemini Study Studio"
    override val toolStudyStudioDesc = "Turn any PDF into interactive flashcards or a multiple-choice quiz automatically."
    override val studyFlashcardsTab = "Flashcards"
    override val studyQuizTab = "Quiz"
    override val studyGenerateFlashcards = "Generate Flashcards"
    override val studyGenerateQuiz = "Generate Quiz"
    override val studyTapToFlip = "Tap card to flip"
    override val studyFrontLabel = "QUESTION"
    override val studyBackLabel = "ANSWER"
    override val studyMasteredLabel = "Mastered"
    override val studyMarkMastered = "Got it"
    override val studyScoreLabel = "Score"
    override val studyRetakeQuiz = "Retake Quiz"
    override val studySaveGuidePdf = "Save Study Guide as PDF"
    override val studyGeneratingHint = "Gemini is building your study set…"

    override val effectsSectionTitle = "Sounds & Touch Effects"
    override val clickSoundsTitle = "Click Sounds"
    override val clickSoundsSubtitle = "Crisp acoustic taps when switching tabs and pressing buttons"
    override val hapticTouchTitle = "Haptic Touch"
    override val hapticTouchSubtitle = "Subtle tactile pulse on cards, controls, and saves"
    override val tapEffectsTitle = "Tap Ripple Spark"
    override val tapEffectsSubtitle = "Luminous editorial ring animation wherever you tap"

    override val securitySectionTitle = "Security"
    override val biometricLockTitle = "Biometric App Lock"
    override val biometricLockSubtitle = "Require fingerprint, face, or device PIN to open the app"
    override val biometricUnavailableMessage = "No fingerprint, face, or screen lock is set up on this device"
    override val biometricPromptTitle = "Master PDF is locked"
    override val biometricPromptSubtitle = "Verify your identity to continue"
    override val unlockBtn = "Unlock"

    override val studioSpotlightBadge = "CREATIVE PDF SUITE"
    override val studioSpotlightTitle = "AI & Pro PDF Studio"
    override val studioSpotlightSubtitle = "Ask Gemini, generate quizzes, sign contracts, scan & compress with one tap."
    override val developedByLabel = "DESIGNED & DEVELOPED BY"
    override val allRightsReservedLabel = "All Rights Reserved"
    override val universityNameLabel = "Imam Ja'afar Al-Sadiq University"

    override val fontSizeSection = "Font Size"
    override val fontSizeSmall = "Small"
    override val fontSizeNormal = "Normal"
    override val fontSizeLarge = "Large"
    override val fontSizeExtraLarge = "Extra"
    override val fontSizeReset = "Reset"
    override val fontSizePreviewTitle = "Master PDF Preview"
    override val fontSizePreviewBody = "Adjust text size smoothly across menus, cards, notes, and AI summaries."
    override val fontDecreaseDesc = "Decrease font size"
    override val fontIncreaseDesc = "Increase font size"

    override val cameraTitle = "PDF Camera"
    override val cameraSubtitle = "Snap documents, ID cards, or notes directly into a crisp PDF."
    override val cameraModeDoc = "Document"
    override val cameraModeCard = "ID / Card"
    override val cameraModePhoto = "Original Photo"
    override val cameraShutterBtn = "Capture Photo"
    override val cameraCaptureAnother = "Capture Next"
    override val cameraSavePdfNow = "Save as PDF Now"
    override val cameraOpenScanner = "Open Full Scanner"
    override val cameraCapturedLabel = "CAPTURED SHOTS"
    override val cameraReadyHint = "Choose a capture mode and tap the shutter to shoot pages directly into PDF."

    override val toolsSearchPlaceholder = "Search tools (merge, sign, compress, AI)…"
    override val toolsCategoryAll = "All"
    override val toolsCategoryAi = "Gemini AI"
    override val toolsCategoryScan = "Scan & Convert"
    override val toolsCategoryEdit = "Edit & Protect"
    override val toolsCategoryCreate = "Create & Bind"
    override val toolsQuickGridTitle = "QUICK ACCESS"
    override val toolsNoResults = "No matching tools found."
    override val toolsBookmarksQuick = "Saved Bookmarks"

    // Link to computer
    override val driveBackupSwitch = "Back up PDF files to Google Drive"
    override val driveBackupHint = "Files go over Wi-Fi to a private app folder in your own Google Drive. The app can't see your other files there. Switching this off keeps the backups."
    override val driveNoBackupYet = "No backup yet"
    override val driveBackingUp = "Backing up…"
    override val driveBackUpNow = "Back up now"
    override val driveNeedsPermission = "Google Drive needs your permission before files can be backed up."
    override val driveGrantPermission = "Give permission"
    override val driveFull = "Your Google Drive is full. Free up space there, then back up again."
    override val driveNoWifi = "No Wi-Fi. The waiting files are backed up once you are connected."
    override val driveUnreachable = "Google Drive can't be reached right now. The app will try again by itself."
    override val driveSomeFailed = "Some files could not be backed up. Try again with “Back up now”."
    override val driveDeclined = "Permission wasn't given, so PDF files are not backed up."
    override val driveNeverBackedUp = "The PDF file of this document was never backed up."
    override val driveRestoreAll = "Restore all PDFs"
    override val driveRestoring = "Restoring…"
    override val driveRestoreNeedsPermission = "Restoring needs your permission to use the app's folder in Google Drive."
    override val driveConnectionNeeded = "Google Drive can't be reached. Check the internet connection and try again."
    override val driveRestoreNeedsWifi = "Connect to Wi-Fi to restore all files."
    override val driveNoSpace = "There isn't enough space on this phone."
    override val driveDamaged = "The backup of this file is damaged and was not restored."
    override val driveSomeNotRestored = "Some files could not be restored. Try again later."
    override val driveFailed = "Google Drive didn't accept the request. Try again later."
    override val driveRestoreFromDrive = "Restore from Google Drive"
    override val driveAccountMissing = "The Google account you signed in with isn't on this phone, or needs to be signed in again. Files are not backed up until you fix that in the phone's settings."
    override val driveRestoreAccountMissing = "Files can't be restored: the Google account you signed in with isn't on this phone, or needs to be signed in again. Fix that in the phone's settings, then try again."
    override val driveNothingToRestore = "None of these documents has a backup in Google Drive."
    override fun driveNotOnPhone(count: Int) = "$count documents are not on this phone"
    override fun driveConflicts(count: Int) = "A different version is in Drive: $count"
    override fun driveGone(count: Int) = "Deleted from your account on another device, not backed up: $count"
    override val driveConflictHint = "Delete the copy on this phone to get the one from Drive"
    override fun driveForeign(count: Int) = "Belongs to another account on this phone: $count"
    override fun driveNotLinked(count: Int) = "Not linked to your account, not backed up: $count"
    override val driveBadge = "Backed up to Google Drive"
    override val cloudInfoSynced = "Info synced"
    override val cloudInfoOnlyHint = "Only settings and document details are synced. PDF files are not backed up while the Google Drive backup is off."
    override fun driveBackedUp(done: Int, total: Int) = "Backed up $done of $total"
    override fun driveLastBackup(time: String) = "Last backup: $time"
    override fun driveWaiting(count: Int) = "Waiting for backup: $count"
    override fun driveTooLarge(count: Int) = "Too large to back up (over 500 MB): $count"
    override fun driveRestored(restored: Int, total: Int) = "Restored $restored of $total"

    override val pcLinkTitle = "Link to computer"
    override val pcLinkIntro = "Sync your PDFs and scans with your computer over the same Wi-Fi. Install Master PDF Sync on the computer, then scan its code."
    override val pcLinkScan = "Scan the computer's code"
    override val pcLinkInvalidCode = "This isn't a Master PDF Sync code."
    override val pcLinkFailed = "Couldn't reach the computer. Make sure both are on the same Wi-Fi and the program is allowed in the Windows firewall."
    override val pcLinkReachable = "Connected"
    override val pcLinkUnreachable = "Not on this network"
    override val pcLinkSyncNow = "Sync now"
    override val pcLinkEnabled = "Automatic sync"
    override val pcLinkSendPrevious = "Send previous files"
    override val pcLinkSendPreviousHint = "Files from before linking are not sent automatically."
    override val pcLinkUnlink = "Unlink"
    override val pcLinkRelink = "The computer removed this link. Scan its code again."
    override val pcLinkWifiOnly = "Sync runs only on Wi-Fi."
    override val pcLinkNeverSynced = "Not synced yet"
    override val pcLinkLinking = "Linking…"
    override val pcLinkSyncing = "Syncing…"
    override val pcLinkScannerUnavailable = "The code scanner isn't ready. Check the internet connection and try again."
    override val pcLinkNotLinked = "Not linked"
    override val pcLinkCodeExpired = "This code has expired or was already used. Show a new code on the computer and scan it."
    override fun pcLinkProgress(sent: Int, total: Int) = "Sent $sent of $total"
    override fun pcLinkLinkedTo(name: String) = "Linked to $name"
    override fun pcLinkLastSync(time: String) = "Last sync: $time"
    override fun pcLinkPending(count: Int) = "Waiting to send: $count"
    override fun pcLinkSkipped(count: Int) = "Could not be sent: $count (too large or unreadable)"
    override fun pcLinkUnlinkConfirm(name: String) = "Unlink from $name? Files already on both devices stay."
    override val pcLinkAddressLabel = "Computer's address"
    override val pcLinkAddressHint = "Shown by Master PDF Sync on the computer."
    override val pcLinkAddressConnect = "Connect"
    override val pcLinkAddressEnter = "Enter address"
    override val pcLinkAddressInvalid = "Enter an address on your network, like 192.168.100.3 or 192.168.100.3:53317."
    override val pcLinkAddressOtherDevice = "Another device answered at this address, not your computer. Nothing was changed."
    override val pcLinkAddressNoAnswer = "Couldn't connect to your computer at this address."
    override val pcLinkAddressSaved = "Connected. The address was saved."
    override val pcLinkConnecting = "Connecting…"
}

object ArabicStrings : AppStrings {
    override val appName = "Master PDF"
    override val tagline = "اقرأ وامسح ضوئياً وعدّل وحوّل ملفات PDF مع مزامنة سحابية"
    override val navLibrary = "الرئيسية"
    override val navStudio = "الأدوات"
    override val navCamera = "الكاميرا"
    override val navScanner = "الماسح"
    override val navBookmarks = "الإشارات"
    override val navProfile = "الإعدادات"

    override val authTitle = "مرحباً بك في Master PDF"
    override val authSubtitle = "يمكنك تسجيل الدخول اختيارياً بحساب Google للاحتفاظ بجميع مشاريعك التي قمت بتعديلها ومسحها ضوئياً وإشاراتك المرجعية ومزامنتها عبر أجهزتك."
    override val authFeatureSync = "مزامنة سحابية اختيارية لمشاريعك المعدّلة وإشاراتك المرجعية"
    override val authFeatureScan = "ماسح ضوئي احترافي بالكاميرا أو استيراد الصور مع فلاتر التحسين"
    override val authFeatureEdit = "أدوات متكاملة للقراءة والتحرير والتعديل والعلامات المائية والتحويل"
    override val signInWithGoogle = "تسجيل الدخول عبر Google"
    override val continueWithoutSignIn = "المتابعة بدون تسجيل دخول"
    override val signOut = "تسجيل الخروج"
    override val signedInAs = "مسجّل الدخول باسم"
    override val guestModeTitle = "وضع الضيف (محلي)"
    override val guestModeSubtitle = "تعمل جميع أدوات PDF محلياً على جهازك. يمكنك تسجيل الدخول عبر Google في أي وقت لنسخ مشاريعك احتياطياً ومزامنتها."
    override val localOnlyBadge = "محلي"
    override val cloudOptionalHint = "تسجيل الدخول اختياري. سجّل الدخول بحساب Google أعلاه متى أردت مزامنة مشاريعك والوصول إليها من أي جهاز."
    override val optionalSignInAction = "تسجيل الدخول"
    override val cloudSynced = "متزامن"
    override val cloudProjectsTitle = "المشاريع المحفوظة في حسابك"
    override val cloudProjectsSubtitle = "جميع المشاريع المعدّلة والمحفوظة المرتبطة بحساب Google الخاص بك"
    override val restoreProject = "فتح ملف PDF"
    override val editDraft = "تعديل المسودة"
    override val syncedProjectsCount = "مشاريع متزامنة"

    override val openPdf = "فتح PDF"
    override val createPdf = "إنشاء PDF"
    override val scanDocument = "مسح ضوئي"
    override val share = "مشاركة"
    override val saveCopy = "حفظ نسخة"
    override val printAction = "طباعة"
    override val digitalSignatureAction = "توقيع رقمي"
    override val digitalSignatureDisclaimer = "يتم التوقيع بهوية ذاتية التوقيع مخزّنة على هذا الجهاز. سيرى من يفتح الملف أنه لم يُعدَّل منذ التوقيع، لكن هوية الموقّع غير موثّقة من جهة معتمدة."
    override val signerNameLabel = "اسم الموقّع"
    override val signatureReasonLabel = "السبب (اختياري)"
    override val ocrAction = "مسح النص (OCR)"
    override val exportToWordAction = "تصدير إلى Word"
    override val rename = "إعادة تسمية"
    override val delete = "حذف"
    override val favorite = "مفضلة"
    override val cancel = "إلغاء"
    override val save = "حفظ"
    override val back = "رجوع"
    override val undoAction = "تراجع"
    override val redoAction = "إعادة"
    override val done = "تم"
    override val searchDocuments = "ابحث بالعنوان أو النص أو الوسوم…"
    override val clearSearch = "مسح البحث"
    override val switchLayout = "تغيير العرض"
    override val moreOptions = "المزيد من الخيارات"
    override val importFromDevice = "استيراد PDF"
    override val applyChanges = "حفظ PDF"

    override val heroTitle = "استوديو Master PDF"
    override val heroSubtitle = "امسح المستندات بالكاميرا، اقرأ وعدّل الصفحات، وحوّل الملفات مع حفظ تلقائي لحسابك."
    override val foliosLabel = "ملفات"
    override val pagesLabel = "صفحة"
    override val emptyLibraryTitle = "لا توجد مستندات بعد"
    override val emptyLibrarySubtitle = "امسح مستنداً بالكاميرا أو افتح ملف PDF من جهازك أو أنشئ مستنداً جديداً."
    override val removePdfTitle = "حذف المستند؟"
    override val removePdfMessage = "هل تريد حذف هذا الملف وإشاراته المرجعية وتعديلاته من مكتبتك؟"
    override val renameDocTitle = "إعادة تسمية المستند"
    override val docTitleLabel = "عنوان المستند"
    override val openedLabel = "فُتح"
    override val onPageLabel = "صفحة"

    override val studioTitle = "أدوات التحرير والتحويل"
    override val studioSubtitle = "مجموعة شاملة لقراءة وتحرير وتعديل ومسح وتحويل ملفات PDF باحترافية."
    override val sectionScanConvert = "المسح الضوئي والتحويل"
    override val sectionEditModify = "التحرير والتعديل"
    override val sectionCreateBind = "الإنشاء والدمج"
    override val toolScannerTitle = "الماسح الضوئي للمستندات"
    override val toolScannerDesc = "التقط بالكاميرا أو استورد صوراً وحسّنها بفلاتر المسح الضوئي وحوّلها لـ PDF."
    override val toolWriteTitle = "كتابة وتحرير إلى PDF"
    override val toolWriteDesc = "اكتب مستندات منسّقة متعددة الصفحات واحفظ مسودتها قابلة للتعديل في حسابك."
    override val toolOrganizeTitle = "تعديل وترتيب الصفحات"
    override val toolOrganizeDesc = "أعد ترتيب الصفحات أو دوّرها 90° أو احذف الصفحات غير المطلوبة."
    override val toolWatermarkTitle = "إضافة علامة مائية وختم"
    override val toolWatermarkDesc = "أضف نصاً مائياً مخصصاً بدرجة شفافية ولون على جميع صفحات الملف."
    override val toolPdfToImagesTitle = "تحويل PDF إلى صور"
    override val toolPdfToImagesDesc = "استخرج صفحات أي ملف PDF كصور PNG أو JPEG عالية الدقة في معرضك."
    override val toolMergeTitle = "دمج ملفات PDF"
    override val toolMergeDesc = "ادمج عدة ملفات PDF بترتيب مخصص في مستند واحد متكامل."
    override val toolWordToPdfTitle = "Word إلى PDF"
    override val toolWordToPdfDesc = "حوّل مستند Word (.docx) إلى ملف PDF جديد (نص فقط)."
    override val toolSplitTitle = "تقسيم واستخراج صفحات"
    override val toolSplitDesc = "استخرج نطاق صفحات محدد من أي ملف PDF إلى ملف جديد مستقل."
    override val toolNUpTitle = "تخطيط عدة صفحات"
    override val toolNUpDesc = "اجمع 2 أو 4 أو 6 أو 9 صفحات في ورقة واحدة للطباعة المضغوطة."
    override val nUpTitle = "تخطيط عدة صفحات"
    override val nUpPagesPerSheetLabel = "عدد الصفحات في الورقة"
    override val nUpGenerateBtn = "إنشاء"
    override val toolImagesTitle = "تحويل الصور إلى PDF"
    override val toolImagesDesc = "اختر صوراً من المعرض واجمعها في ملف PDF أنيق بإطار أو بملء الصفحة."
    override val toolCompareTitle = "مقارنة ملفات PDF"
    override val toolCompareDesc = "قارن نص مستندين جنبًا إلى جنب وأبرز ما تغيّر بالضبط."
    override val compareDocALabel = "النسخة الأصلية"
    override val compareDocBLabel = "النسخة المعدّلة"
    override val compareConfirmBtn = "قارن"
    override val compareNewComparisonBtn = "مقارنة جديدة"
    override val compareAddedLabel = "أُضيف"
    override val compareRemovedLabel = "حُذف"
    override val compareNoDifferencesMessage = "لا توجد فروقات نصية بين هذين المستندين."
    override val importDeviceTitle = "استيراد ملف PDF من الجهاز"
    override val importDeviceDesc = "افتح أي ملف PDF من جهازك بأمان عبر مدير الملفات."
    override val reminderMenuItem = "تعيين تذكير"
    override val reminderDialogTitle = "تذكير المستند"
    override val reminderNoneSet = "لا يوجد تذكير محدد"
    override val reminderPickTimeBtn = "اختر التاريخ والوقت"
    override val reminderClearBtn = "إلغاء التذكير"

    override val scannerTitle = "الماسح الضوئي للمستندات"
    override val scannerCameraBtn = "التقاط بالكاميرا"
    override val scannerGalleryBtn = "استيراد صور"
    override val scannerFilterLabel = "فلتر التحسين الضوئي"
    override val scannerRotate = "تدوير 90°"
    override val scanCompareHold = "اضغط مطولًا لعرض الأصلي"
    override val scanCompareToggleAction = "عرض الأصلي أو إخفاؤه"
    override val scanCompareOriginal = "الأصلي"
    override val scanCompareStateOriginal = "يعرض الأصلي"
    override val scanCompareStateProcessed = "يعرض الصفحة المعالجة"
    override val scannerCompileBtn = "حفظ المسح كـ PDF"
    override val scannerEmptyHint = "التقط صوراً بالكاميرا أو استورد صوراً من المعرض لتحويلها بذكاء إلى مستند PDF ممسوح ضوئياً."
    override val scannerCameraDenied = "نحتاج إذن الكاميرا للمسح الضوئي. يمكنك أيضاً استيراد الصور من المعرض."
    override val scannerPagesCount = "الصفحات الممسوحة"

    override val organizerTitle = "محرر وترتيب الصفحات"
    override val organizerSubtitle = "أعد ترتيب الصفحات أو دوّرها أو احذفها ثم احفظ نسخة PDF معدّلة."
    override val organizerSaveBtn = "حفظ الملف المعدّل"
    override val organizerSelectDoc = "اختر ملف PDF لتعديله"
    override val organizerRotatePage = "تدوير 90°"
    override val organizerRemovePage = "حذف الصفحة"
    override val organizerCropPage = "اقتصاص الصفحة"
    override val cropMarginsTitle = "هوامش الاقتصاص"
    override val cropLeftLabel = "يسار"
    override val cropTopLabel = "أعلى"
    override val cropRightLabel = "يمين"
    override val cropBottomLabel = "أسفل"
    override val organizerPagesRemaining = "عدد الصفحات"

    override val watermarkTitle = "العلامة المائية والختم"
    override val watermarkTextLabel = "نص العلامة المائية"
    override val watermarkPlaceholder = "مثال: سري، مسودة، معتمد، CONFIDENTIAL"
    override val watermarkOpacity = "الشفافية"
    override val watermarkColor = "لون الختم"
    override val watermarkApplyBtn = "تطبيق العلامة المائية"

    override val pdfToImagesTitle = "تحويل PDF إلى صور"
    override val pdfToImagesFormat = "صيغة الصور"
    override val pdfToImagesExportBtn = "تصدير إلى المعرض"
    override val pdfToImagesSuccess = "تم حفظ صور الصفحات في معرض جهازك"

    override val authorSubtitleLabel = "اسم المؤلف أو العنوان الفرعي (اختياري)"
    override val paperStyleLabel = "ستايل الورقة"
    override val pageDimensionsLabel = "مقاس الصفحة"
    override val docContentLabel = "محتوى المستند"
    override val docContentPlaceholder = "اكتب أو الصق النص هنا. يتم تقسيم النص الطويل تلقائياً إلى صفحات PDF وحفظه في حسابك."
    override val wordsLabel = "كلمة"
    override val mergeSelectHint = "اختر ملفين أو أكثر بالترتيب المطلوب"
    override val mergeBtn = "دمج الملفات"
    override val splitRangeLabel = "نطاق الصفحات"
    override val fromPage = "من صفحة"
    override val toPage = "إلى صفحة"
    override val extractBtn = "استخراج"
    override val sourceDocument = "المستند المصدر"
    override val newPdfTitle = "عنوان ملف PDF الجديد"
    override val selectPhotosGallery = "اختر صوراً من المعرض"
    override val addMorePhotos = "إضافة المزيد من الصور"
    override val bindPdf = "تحويل إلى PDF"

    override val bookmarksTitle = "الإشارات المرجعية والملاحظات"
    override val bookmarksSubtitle = "الصفحات المعلّمة وملاحظات القراءة المتزامنة مع حسابك."
    override val bookmarksEmptyTitle = "لا توجد إشارات مرجعية بعد"
    override val bookmarksEmptySubtitle = "اضغط على أيقونة الإشارة المرجعية أثناء قراءة أي PDF لحفظ الصفحات المهمة."
    override val bookmarkPageTitle = "حفظ إشارة للصفحة"
    override val editBookmarkTitle = "تعديل الإشارة المرجعية"
    override val bookmarkLabelField = "عنوان الإشارة"
    override val bookmarkNoteField = "ملاحظة قراءة (اختياري)"

    override val readerPages = "الصفحات"
    override val readerMarkup = "رسم وتظليل"
    override val readerMark = "إشارة"
    override val readerJumpToPage = "الانتقال إلى صفحة"
    override val readerExportAnnotated = "حفظ PDF مع التعديلات"
    override val readerUndo = "تراجع"
    override val readerClearPage = "مسح الصفحة"
    override val readerOpening = "جارٍ فتح الملف…"
    override val readerDrawingOnPage = "الرسم على الصفحة"

    override val settingsTitle = "الإعدادات والمظهر والحساب"
    override val settingsSubtitle = "خصّص شكل Master PDF واختر اللغة العربية أو الإنجليزية وأدِر مزامنة مشاريعك."
    override val languageSection = "اللغة / LANGUAGE"
    override val themeModeSection = "وضع الإضاءة"
    override val stylePaletteSection = "الثيمات والستايلات"
    override val accountSection = "حساب Google والمزامنة"
    override val languageArabic = "العربية"
    override val languageEnglish = "English"

    override val sectionGeminiAi = "الذكاء الاصطناعي GEMINI"
    override val aiAssistantTitle = "مساعد Gemini لملفات PDF"
    override val aiAssistantSubtitle = "لخّص وترجم واستخرج النص بدقة وتحدث مباشرة مع أي ملف PDF عبر Gemini."
    override val toolAiAssistantTitle = "مساعد Gemini الذكي لـ PDF"
    override val toolAiAssistantDesc = "تلخيص فوري، ترجمة عربي/إنجليزي، استخراج النص (OCR)، ومحادثة ذكية مع ملفاتك."
    override val aiSelectDocument = "اختر ملف PDF للتحليل"
    override val aiActionSummarize = "تلخيص"
    override val aiActionTranslate = "ترجمة"
    override val aiActionExtractText = "استخراج النص"
    override val aiActionKeyPoints = "أهم النقاط"
    override val aiProviderSettingsTitle = "إعدادات المساعد الذكي"
    override val aiProviderSettingsSubtitle = "Gemini يعمل مباشرة بدون إعداد. أما ChatGPT فيحتاج مفتاح OpenAI API الخاص بك."
    override val aiProviderGemini = "Gemini"
    override val aiProviderChatGpt = "ChatGPT"
    override val aiOpenAiKeyLabel = "مفتاح OpenAI API"
    override val aiOpenAiKeyHint = "يُحفظ على جهازك فقط ويُرسل مباشرة إلى OpenAI. احصل على مفتاح من platform.openai.com."
    override val aiGeminiKeyLabel = "مفتاح Gemini API الخاص بك (اختياري)"
    override val aiGeminiKeyHint = "اتركه فارغًا لاستخدام الحصة المجانية المشتركة. أضف مفتاحك من aistudio.google.com لتحصل على حصتك الخاصة الأكبر. يُحفظ على جهازك فقط ويُرسل مباشرة إلى Google."
    override val aiInputPlaceholder = "اسأل Gemini أي سؤال حول هذا الملف…"
    override val aiSend = "إرسال"
    override val aiThinking = "جارٍ تحليل المستند عبر Gemini…"
    override val aiClearChat = "مسح المحادثة"
    override val aiSaveAsPdf = "حفظ كـ PDF"
    override val aiAskAction = "تحليل عبر Gemini"
    override val aiComposerCardTitle = "الكتابة الذكية عبر Gemini"
    override val aiComposerPlaceholder = "اكتب وصف المستند المطلوب إنشاؤه أو تحسينه (مثال: تقرير عمل، ملخص اجتماع)…"
    override val aiComposerGenerate = "توليد النص"

    override val toolSignatureTitle = "التوقيع الإلكتروني والختم"
    override val toolSignatureDesc = "ارسم واحفظ توقيعك بخط اليد وأضفه مع نص أو تاريخ مباشرةً على أي صفحة PDF."
    override val signaturePadHint = "ارسم توقيعك هنا"
    override val signatureSaveBtn = "حفظ التوقيع"
    override val signatureSavedList = "التواقيع المحفوظة"
    override val signatureClear = "مسح"
    override val signatureNameLabel = "اسم التوقيع"
    override val signatureTextStampLabel = "نص إضافي أو ختم (اختياري)"
    override val signatureIncludeDate = "إضافة تاريخ اليوم تلقائياً"
    override val signatureAllPages = "تطبيق على جميع الصفحات"
    override val signatureSizeLabel = "حجم التوقيع"
    override val signaturePlacementHint = "اضغط أو اسحب على معاينة الصفحة لتحديد موقع التوقيع"
    override val signatureApplyBtn = "حفظ الملف الموقّع"

    override val toolBatchTitle = "أدوات دفعية"
    override val toolBatchDesc = "ضغط أو إضافة علامة مائية لعدة ملفات PDF دفعة واحدة."
    override val batchSelectAll = "تحديد الكل"
    override val batchRunBtn = "تشغيل على المحدد"
    override val batchResultMessage = "تم: نجح {success}، فشل {failure}"
    override val batchTagOp = "إضافة وسم"
    override val batchRenameOp = "إعادة تسمية"
    override val batchTagInputLabel = "الوسم المضاف"
    override val batchRenameFindLabel = "النص المطلوب استبداله (اختياري)"
    override val batchRenameReplaceLabel = "النص البديل / المُضاف"

    override val toolFormFillTitle = "تعبئة نموذج PDF"
    override val toolFormFillDesc = "عبّئ الحقول النصية ومربعات الاختيار وقوائم الاختيار في نموذج PDF قابل للتعبئة."
    override val formFillNoFieldsMessage = "لا توجد حقول قابلة للتعبئة في هذا الملف."
    override val formFillSaveBtn = "حفظ النموذج المعبّأ"

    override val toolCompressProtectTitle = "ضغط وقفل PDF بكلمة مرور"
    override val toolCompressProtectDesc = "قلّل حجم ملفات PDF الكبيرة للمشاركة أو احمِ ملفاتك الحساسة بكلمة مرور مشفرة."
    override val compressTab = "ضغط الملف"
    override val protectTab = "قفل بكلمة مرور"
    override val compressQualityLabel = "مستوى الضغط"
    override val compressHigh = "جودة عالية"
    override val compressBalanced = "متوازن"
    override val compressSmall = "أصغر حجم"
    override val compressBtn = "ضغط الملف"
    override val compressSavingsLabel = "تم التوفير"
    override val protectPasswordLabel = "كلمة المرور"
    override val protectConfirmLabel = "تأكيد كلمة المرور"
    override val protectPasswordMismatch = "كلمتا المرور غير متطابقتين."
    override val protectPasswordShort = "يجب أن تتكون كلمة المرور من 4 أحرف على الأقل."
    override val protectApplyBtn = "حماية الملف بكلمة مرور"
    override val protectUnlockTitle = "ملف محمي بكلمة مرور"
    override val protectUnlockHint = "أدخل كلمة المرور لفتح هذا المستند وقراءته."
    override val protectUnlockBtn = "فتح الملف"
    override val protectWrongPassword = "كلمة المرور غير صحيحة، حاول مجدداً."
    override val protectRemoveLock = "إزالة القفل"
    override val protectLockedBadge = "محمي"

    override val foldersAllLabel = "كل المجلدات"
    override val folderNewBtn = "مجلد جديد"
    override val folderParentLabel = "المجلد الأصل (اختياري)"
    override val folderNoParentOption = "بلا"
    override val folderCreateTitle = "إنشاء مجلد جديد"
    override val folderNameLabel = "اسم المجلد"
    override val folderColorLabel = "لون المجلد"
    override val folderMoveMenu = "المجلد والوسوم"
    override val folderNoneLabel = "بدون مجلد"
    override val tagsFieldLabel = "الوسوم (مفصولة بفاصلة)"
    override val tagsFieldHint = "مثال: عمل، فواتير، عاجل"
    override val folderDeleteTitle = "حذف المجلد؟"

    override val readAloudAction = "قراءة صوتية"
    override val readAloudPlaying = "جارٍ القراءة بالصوت…"
    override val readAloudPreparing = "جارٍ استخراج النص للقراءة الصوتية…"
    override val readAloudStop = "إيقاف"
    override val readAloudSpeed = "السرعة"
    override val readAloudUnavailable = "محرك النطق الصوتي غير متاح حالياً على هذا الجهاز."

    override val toolStudyStudioTitle = "استوديو الدراسة الذكي Gemini"
    override val toolStudyStudioDesc = "حوّل أي ملف PDF تلقائياً إلى بطاقات مراجعة تفاعلية أو اختبار أسئلة وأجوبة."
    override val studyFlashcardsTab = "بطاقات المراجعة"
    override val studyQuizTab = "اختبار تفاعلي"
    override val studyGenerateFlashcards = "توليد بطاقات المراجعة"
    override val studyGenerateQuiz = "توليد اختبار"
    override val studyTapToFlip = "اضغط لقلب البطاقة"
    override val studyFrontLabel = "السؤال"
    override val studyBackLabel = "الإجابة"
    override val studyMasteredLabel = "تم إتقانها"
    override val studyMarkMastered = "أتقنتها"
    override val studyScoreLabel = "النتيجة"
    override val studyRetakeQuiz = "إعادة الاختبار"
    override val studySaveGuidePdf = "حفظ ملخص الدراسة كـ PDF"
    override val studyGeneratingHint = "يقوم Gemini بإعداد مواد الدراسة…"

    override val effectsSectionTitle = "الأصوات وتأثيرات اللمس"
    override val clickSoundsTitle = "أصوات النقرات"
    override val clickSoundsSubtitle = "أصوات نقر ناعمة وواضحة عند الضغط على الأزرار والتنقل"
    override val hapticTouchTitle = "الاهتزاز اللمسي"
    override val hapticTouchSubtitle = "نبضة لمسية لطيفة عند التفاعل مع البطاقات والحفظ"
    override val tapEffectsTitle = "تأثير اللمس المضيء"
    override val tapEffectsSubtitle = "حلقة ضوئية وبريق أنيق يتفاعل مع كل نقرة على الشاشة"

    override val securitySectionTitle = "الأمان"
    override val biometricLockTitle = "قفل بيومتري للتطبيق"
    override val biometricLockSubtitle = "اطلب بصمة الإصبع أو الوجه أو رمز القفل لفتح التطبيق"
    override val biometricUnavailableMessage = "لا توجد بصمة أو وجه أو قفل شاشة مُفعّل على هذا الجهاز"
    override val biometricPromptTitle = "التطبيق مقفل"
    override val biometricPromptSubtitle = "تحقق من هويتك للمتابعة"
    override val unlockBtn = "فتح القفل"

    override val studioSpotlightBadge = "استوديو PDF المتكامل"
    override val studioSpotlightTitle = "أدوات الذكاء والاحتراف"
    override val studioSpotlightSubtitle = "اسأل Gemini، أنشئ اختبارات، وقّع مستنداتك، امسح ضوئياً واضغط ملفاتك بلمسة واحدة."
    override val developedByLabel = "تصميم وتطوير"
    override val allRightsReservedLabel = "جميع الحقوق محفوظة"
    override val universityNameLabel = "جامعة الإمام جعفر الصادق (ع)"

    override val fontSizeSection = "حجم الخط"
    override val fontSizeSmall = "صغير"
    override val fontSizeNormal = "عادي"
    override val fontSizeLarge = "كبير"
    override val fontSizeExtraLarge = "أكبر"
    override val fontSizeReset = "افتراضي"
    override val fontSizePreviewTitle = "معاينة خط Master PDF"
    override val fontSizePreviewBody = "يمكنك تكبير الخط وتصغيره بسلاسة في جميع الشاشات والبطاقات وملخصات الذكاء."
    override val fontDecreaseDesc = "تصغير الخط"
    override val fontIncreaseDesc = "تكبير الخط"

    override val cameraTitle = "كاميرا PDF السريعة"
    override val cameraSubtitle = "صوّر المستندات أو الهويات أو الملاحظات وحوّلها فوراً إلى ملف PDF واضح."
    override val cameraModeDoc = "مستند ذكي"
    override val cameraModeCard = "هوية / بطاقة"
    override val cameraModePhoto = "صورة أصلية"
    override val cameraShutterBtn = "التقاط صورة"
    override val cameraCaptureAnother = "التقاط صفحة أخرى"
    override val cameraSavePdfNow = "حفظ كـ PDF الآن"
    override val cameraOpenScanner = "فتح الماسح المتقدم"
    override val cameraCapturedLabel = "اللقطات الملتقطة"
    override val cameraReadyHint = "اختر نمط التصوير واضغط زر الكاميرا لالتقاط الصفحات وتحويلها مباشرةً إلى PDF."

    override val toolsSearchPlaceholder = "ابحث في الأدوات (دمج، توقيع، ضغط، ذكاء)…"
    override val toolsCategoryAll = "الكل"
    override val toolsCategoryAi = "الذكاء الاصطناعي"
    override val toolsCategoryScan = "المسح والتحويل"
    override val toolsCategoryEdit = "التحرير والحماية"
    override val toolsCategoryCreate = "الإنشاء والدمج"
    override val toolsQuickGridTitle = "الأكثر استخداماً"
    override val toolsNoResults = "لم يتم العثور على أداة مطابقة."
    override val toolsBookmarksQuick = "الإشارات المرجعية"

    // Link to computer
    override val driveBackupSwitch = "نسخ ملفات PDF احتياطيًا إلى Google Drive"
    override val driveBackupHint = "تُرسل الملفات عبر Wi-Fi إلى مجلد خاص بالتطبيق في حسابك على Google Drive. لا يرى التطبيق ملفاتك الأخرى هناك. إيقاف هذا الخيار لا يحذف النسخ الموجودة."
    override val driveNoBackupYet = "لا توجد نسخة احتياطية بعد"
    override val driveBackingUp = "جارٍ النسخ الاحتياطي…"
    override val driveBackUpNow = "نسخ احتياطي الآن"
    override val driveNeedsPermission = "يحتاج Google Drive إلى إذنك قبل نسخ الملفات احتياطيًا."
    override val driveGrantPermission = "منح الإذن"
    override val driveFull = "مساحة Google Drive لديك ممتلئة. وفّر مساحة هناك ثم أعد النسخ."
    override val driveNoWifi = "لا يوجد اتصال Wi-Fi. ستُنسخ الملفات المنتظرة عند الاتصال."
    override val driveUnreachable = "تعذّر الوصول إلى Google Drive الآن. سيحاول التطبيق مجددًا تلقائيًا."
    override val driveSomeFailed = "تعذّر نسخ بعض الملفات. حاول مجددًا بالضغط على «نسخ احتياطي الآن»."
    override val driveDeclined = "لم يُمنح الإذن، لذلك لا تُنسخ ملفات PDF احتياطيًا."
    override val driveNeverBackedUp = "ملف PDF لهذا المستند لم يُحفظ في النسخة الاحتياطية."
    override val driveRestoreAll = "استعادة كل الملفات"
    override val driveRestoring = "جارٍ الاستعادة…"
    override val driveRestoreNeedsPermission = "تحتاج الاستعادة إلى إذنك لاستخدام مجلد التطبيق في Google Drive."
    override val driveConnectionNeeded = "تعذّر الوصول إلى Google Drive. تحقق من الإنترنت وحاول مجددًا."
    override val driveRestoreNeedsWifi = "اتصل بشبكة Wi-Fi لاستعادة كل الملفات."
    override val driveNoSpace = "لا توجد مساحة كافية على هذا الهاتف."
    override val driveDamaged = "النسخة الاحتياطية لهذا الملف تالفة ولم تُستعد."
    override val driveSomeNotRestored = "تعذّرت استعادة بعض الملفات. حاول لاحقًا."
    override val driveFailed = "لم يقبل Google Drive الطلب. حاول لاحقًا."
    override val driveRestoreFromDrive = "استعادة من Google Drive"
    override val driveAccountMissing = "حساب Google الذي سجّلت الدخول به غير موجود على هذا الهاتف أو يحتاج إلى تسجيل الدخول من جديد. لن تُنسخ الملفات حتى تصلح ذلك من إعدادات الهاتف."
    override val driveRestoreAccountMissing = "تعذّرت الاستعادة: حساب Google الذي سجّلت الدخول به غير موجود على هذا الهاتف أو يحتاج إلى تسجيل الدخول من جديد. أصلح ذلك من إعدادات الهاتف ثم حاول مجددًا."
    override val driveNothingToRestore = "لا توجد نسخة احتياطية لأي من هذه المستندات في Google Drive."
    override fun driveNotOnPhone(count: Int) = "$count من مستنداتك غير موجودة على هذا الهاتف"
    override fun driveConflicts(count: Int) = "توجد نسخة مختلفة في Drive: $count"
    override fun driveGone(count: Int) = "حُذفت من حسابك على جهاز آخر ولا تُنسخ احتياطيًا: $count"
    override val driveConflictHint = "احذف النسخة الموجودة على هذا الهاتف لتستعيد نسخة Drive"
    override fun driveForeign(count: Int) = "تخص حسابًا آخر على هذا الهاتف: $count"
    override fun driveNotLinked(count: Int) = "غير مرتبطة بحسابك ولم تُحفظ: $count"
    override val driveBadge = "محفوظ في Google Drive"
    override val cloudInfoSynced = "البيانات متزامنة"
    override val cloudInfoOnlyHint = "تتم مزامنة الإعدادات وبيانات المستندات فقط. لا تُنسخ ملفات PDF احتياطيًا ما دام النسخ إلى Google Drive متوقفًا."
    override fun driveBackedUp(done: Int, total: Int) = "نُسخ $done من $total"
    override fun driveLastBackup(time: String) = "آخر نسخ احتياطي: $time"
    override fun driveWaiting(count: Int) = "بانتظار النسخ: $count"
    override fun driveTooLarge(count: Int) = "أكبر من أن تُنسخ (أكثر من 500 ميغابايت): $count"
    override fun driveRestored(restored: Int, total: Int) = "استُعيد $restored من $total"

    override val pcLinkTitle = "ربط بالكمبيوتر"
    override val pcLinkIntro = "زامن ملفات PDF والمسح الضوئي مع الكمبيوتر عبر نفس شبكة Wi-Fi. ثبّت برنامج Master PDF Sync على الكمبيوتر، ثم امسح الرمز الذي يعرضه."
    override val pcLinkScan = "امسح رمز الكمبيوتر"
    override val pcLinkInvalidCode = "هذا ليس رمز Master PDF Sync."
    override val pcLinkFailed = "تعذّر الوصول إلى الكمبيوتر. تأكد أن الجهازين على نفس شبكة Wi-Fi وأن البرنامج مسموح في جدار حماية ويندوز."
    override val pcLinkReachable = "متصل"
    override val pcLinkUnreachable = "غير موجود على هذه الشبكة"
    override val pcLinkSyncNow = "مزامنة الآن"
    override val pcLinkEnabled = "المزامنة التلقائية"
    override val pcLinkSendPrevious = "إرسال الملفات السابقة"
    override val pcLinkSendPreviousHint = "الملفات الموجودة قبل الربط لا تُرسل تلقائيًا."
    override val pcLinkUnlink = "إلغاء الربط"
    override val pcLinkRelink = "ألغى الكمبيوتر هذا الربط. امسح الرمز من جديد."
    override val pcLinkWifiOnly = "تعمل المزامنة على Wi-Fi فقط."
    override val pcLinkNeverSynced = "لم تتم أي مزامنة بعد"
    override val pcLinkLinking = "جارٍ الربط…"
    override val pcLinkSyncing = "جارٍ المزامنة…"
    override val pcLinkScannerUnavailable = "ماسح الرموز غير جاهز. تحقق من الإنترنت وحاول مجددًا."
    override val pcLinkNotLinked = "غير مرتبط"
    override val pcLinkCodeExpired = "انتهت صلاحية هذا الرمز أو استُخدم من قبل. اعرض رمزًا جديدًا على الكمبيوتر وامسحه."
    override fun pcLinkProgress(sent: Int, total: Int) = "أُرسل $sent من $total"
    override fun pcLinkLinkedTo(name: String) = "مرتبط بـ $name"
    override fun pcLinkLastSync(time: String) = "آخر مزامنة: $time"
    override fun pcLinkPending(count: Int) = "بانتظار الإرسال: $count"
    override fun pcLinkSkipped(count: Int) = "تعذّر إرسال: $count (كبيرة جدًا أو غير قابلة للقراءة)"
    override fun pcLinkUnlinkConfirm(name: String) = "إلغاء الربط بـ $name؟ تبقى الملفات الموجودة على الجهازين كما هي."
    override val pcLinkAddressLabel = "عنوان الكمبيوتر"
    override val pcLinkAddressHint = "يعرضه برنامج Master PDF Sync على الكمبيوتر."
    override val pcLinkAddressConnect = "اتصال"
    override val pcLinkAddressEnter = "أدخل العنوان"
    override val pcLinkAddressInvalid = "أدخل عنوانًا على شبكتك، مثل 192.168.100.3 أو 192.168.100.3:53317."
    override val pcLinkAddressOtherDevice = "ردّ على هذا العنوان جهاز آخر وليس كمبيوترك. لم يتغير شيء."
    override val pcLinkAddressNoAnswer = "تعذّر الاتصال بالكمبيوتر على هذا العنوان."
    override val pcLinkAddressSaved = "تم الاتصال وحُفظ العنوان."
    override val pcLinkConnecting = "جارٍ الاتصال…"
}

fun stringsFor(language: AppLanguage): AppStrings =
    if (language == AppLanguage.AR) ArabicStrings else EnglishStrings

val LocalAppStrings = staticCompositionLocalOf<AppStrings> { ArabicStrings }
