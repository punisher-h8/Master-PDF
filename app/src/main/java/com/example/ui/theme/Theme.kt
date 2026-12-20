package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.data.AppLanguage
import com.example.data.AppStylePalette
import com.example.data.AppearanceSettings
import com.example.data.ThemeMode
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.i18n.stringsFor

private fun crimsonLight() = lightColorScheme(
    primary = VermilionPrimary,
    onPrimary = VermilionOnPrimary,
    primaryContainer = VermilionContainer,
    onPrimaryContainer = VermilionOnContainer,
    secondary = SlateTealSecondary,
    onSecondary = SlateTealOnSecondary,
    secondaryContainer = SlateTealContainer,
    onSecondaryContainer = SlateTealOnContainer,
    tertiary = OchreTertiary,
    onTertiary = OchreOnTertiary,
    tertiaryContainer = OchreContainer,
    onTertiaryContainer = OchreOnContainer,
    background = PaperBackground,
    onBackground = CarbonInk,
    surface = PaperSurface,
    onSurface = CarbonInk,
    surfaceVariant = PaperSurfaceContainer,
    onSurfaceVariant = GraphiteMuted,
    surfaceContainerLowest = PaperSurfaceContainerLowest,
    surfaceContainerLow = PaperSurfaceContainerLow,
    surfaceContainer = PaperSurfaceContainer,
    surfaceContainerHigh = PaperSurfaceContainerHigh,
    surfaceContainerHighest = PaperSurfaceContainerHighest,
    outline = HairlineOutline,
    outlineVariant = HairlineOutlineVariant
)

private fun crimsonDark() = darkColorScheme(
    primary = CoralPrimaryDark,
    onPrimary = CoralOnPrimaryDark,
    primaryContainer = CoralContainerDark,
    onPrimaryContainer = CoralOnContainerDark,
    secondary = TealSecondaryDark,
    onSecondary = TealOnSecondaryDark,
    secondaryContainer = TealContainerDark,
    onSecondaryContainer = TealOnContainerDark,
    tertiary = AmberTertiaryDark,
    onTertiary = AmberOnTertiaryDark,
    tertiaryContainer = AmberContainerDark,
    onTertiaryContainer = AmberOnContainerDark,
    background = ObsidianBackground,
    onBackground = IvoryInk,
    surface = ObsidianSurface,
    onSurface = IvoryInk,
    surfaceVariant = ObsidianSurfaceContainer,
    onSurfaceVariant = AshMuted,
    surfaceContainerLowest = ObsidianSurfaceContainerLowest,
    surfaceContainerLow = ObsidianSurfaceContainerLow,
    surfaceContainer = ObsidianSurfaceContainer,
    surfaceContainerHigh = ObsidianSurfaceContainerHigh,
    surfaceContainerHighest = ObsidianSurfaceContainerHighest,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant
)

private fun royalIndigoLight() = lightColorScheme(
    primary = IndigoPrimary,
    onPrimary = Color.White,
    primaryContainer = IndigoContainer,
    onPrimaryContainer = IndigoOnContainer,
    secondary = IndigoSecondary,
    onSecondary = Color.White,
    secondaryContainer = IndigoSecondaryContainer,
    onSecondaryContainer = Color(0xFF042F2E),
    tertiary = OchreTertiary,
    onTertiary = Color.White,
    tertiaryContainer = OchreContainer,
    onTertiaryContainer = OchreOnContainer,
    background = IndigoLightBg,
    onBackground = Color(0xFF151828),
    surface = IndigoLightSurface,
    onSurface = Color(0xFF151828),
    surfaceVariant = IndigoLightContainer,
    onSurfaceVariant = Color(0xFF50566E),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = IndigoLightLow,
    surfaceContainer = IndigoLightContainer,
    surfaceContainerHigh = Color(0xFFDADFF0),
    surfaceContainerHighest = Color(0xFFCFD5EA),
    outline = Color(0xFFC2C8DC),
    outlineVariant = Color(0xFFDCE1F0)
)

private fun royalIndigoDark() = darkColorScheme(
    primary = IndigoDarkPrimary,
    onPrimary = Color(0xFF0D144C),
    primaryContainer = IndigoDarkContainer,
    onPrimaryContainer = IndigoContainer,
    secondary = Color(0xFF5EEAD4),
    onSecondary = Color(0xFF003731),
    secondaryContainer = Color(0xFF115E59),
    onSecondaryContainer = IndigoSecondaryContainer,
    tertiary = AmberTertiaryDark,
    onTertiary = AmberOnTertiaryDark,
    tertiaryContainer = AmberContainerDark,
    onTertiaryContainer = AmberOnContainerDark,
    background = IndigoDarkBg,
    onBackground = Color(0xFFECEFFA),
    surface = IndigoDarkSurface,
    onSurface = Color(0xFFECEFFA),
    surfaceVariant = IndigoDarkLow,
    onSurfaceVariant = Color(0xFFA6AFCB),
    surfaceContainerLowest = Color(0xFF0A0C14),
    surfaceContainerLow = IndigoDarkLow,
    surfaceContainer = Color(0xFF22273D),
    surfaceContainerHigh = Color(0xFF2B314C),
    surfaceContainerHighest = Color(0xFF353C5C),
    outline = Color(0xFF4C5476),
    outlineVariant = Color(0xFF2E344D)
)

private fun emeraldLight() = lightColorScheme(
    primary = EmeraldPrimary,
    onPrimary = Color.White,
    primaryContainer = EmeraldContainer,
    onPrimaryContainer = EmeraldOnContainer,
    secondary = EmeraldSecondary,
    onSecondary = Color.White,
    secondaryContainer = EmeraldSecondaryContainer,
    onSecondaryContainer = Color(0xFF341C00),
    tertiary = SlateTealSecondary,
    onTertiary = Color.White,
    tertiaryContainer = SlateTealContainer,
    onTertiaryContainer = SlateTealOnContainer,
    background = EmeraldLightBg,
    onBackground = Color(0xFF14201B),
    surface = Color.White,
    onSurface = Color(0xFF14201B),
    surfaceVariant = EmeraldLightContainer,
    onSurfaceVariant = Color(0xFF4A5D55),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = EmeraldLightLow,
    surfaceContainer = EmeraldLightContainer,
    surfaceContainerHigh = Color(0xFFD2E2DA),
    surfaceContainerHighest = Color(0xFFC7DAD1),
    outline = Color(0xFFB7CBC2),
    outlineVariant = Color(0xFFD5E3DC)
)

private fun emeraldDark() = darkColorScheme(
    primary = EmeraldDarkPrimary,
    onPrimary = Color(0xFF003828),
    primaryContainer = EmeraldDarkContainer,
    onPrimaryContainer = EmeraldContainer,
    secondary = AmberTertiaryDark,
    onSecondary = AmberOnTertiaryDark,
    secondaryContainer = AmberContainerDark,
    onSecondaryContainer = AmberOnContainerDark,
    tertiary = TealSecondaryDark,
    onTertiary = TealOnSecondaryDark,
    tertiaryContainer = TealContainerDark,
    onTertiaryContainer = TealOnContainerDark,
    background = EmeraldDarkBg,
    onBackground = Color(0xFFE7F3EE),
    surface = EmeraldDarkSurface,
    onSurface = Color(0xFFE7F3EE),
    surfaceVariant = EmeraldDarkLow,
    onSurfaceVariant = Color(0xFF9EB5AB),
    surfaceContainerLowest = Color(0xFF090E0C),
    surfaceContainerLow = EmeraldDarkLow,
    surfaceContainer = Color(0xFF20312C),
    surfaceContainerHigh = Color(0xFF283C36),
    surfaceContainerHighest = Color(0xFF324942),
    outline = Color(0xFF476259),
    outlineVariant = Color(0xFF293B35)
)

private fun obsidianGoldLight() = lightColorScheme(
    primary = GoldPrimary,
    onPrimary = Color.White,
    primaryContainer = GoldContainer,
    onPrimaryContainer = GoldOnContainer,
    secondary = GoldSecondary,
    onSecondary = Color.White,
    secondaryContainer = GoldSecondaryContainer,
    onSecondaryContainer = Color(0xFF13202E),
    tertiary = VermilionPrimary,
    onTertiary = Color.White,
    tertiaryContainer = VermilionContainer,
    onTertiaryContainer = VermilionOnContainer,
    background = GoldLightBg,
    onBackground = Color(0xFF1D1A15),
    surface = Color.White,
    onSurface = Color(0xFF1D1A15),
    surfaceVariant = GoldLightContainer,
    onSurfaceVariant = Color(0xFF61594B),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = GoldLightLow,
    surfaceContainer = GoldLightContainer,
    surfaceContainerHigh = Color(0xFFE1D6C3),
    surfaceContainerHighest = Color(0xFFD8CCB6),
    outline = Color(0xFFCEC1AA),
    outlineVariant = Color(0xFFE5DBC9)
)

private fun obsidianGoldDark() = darkColorScheme(
    primary = GoldDarkPrimary,
    onPrimary = Color(0xFF422A00),
    primaryContainer = GoldDarkContainer,
    onPrimaryContainer = GoldContainer,
    secondary = Color(0xFFB1C7DD),
    onSecondary = Color(0xFF1B3044),
    secondaryContainer = Color(0xFF31475B),
    onSecondaryContainer = GoldSecondaryContainer,
    tertiary = CoralPrimaryDark,
    onTertiary = CoralOnPrimaryDark,
    tertiaryContainer = CoralContainerDark,
    onTertiaryContainer = CoralOnContainerDark,
    background = GoldDarkBg,
    onBackground = Color(0xFFF6F1E7),
    surface = GoldDarkSurface,
    onSurface = Color(0xFFF6F1E7),
    surfaceVariant = GoldDarkLow,
    onSurfaceVariant = Color(0xFFB9B0A0),
    surfaceContainerLowest = Color(0xFF0A0908),
    surfaceContainerLow = GoldDarkLow,
    surfaceContainer = Color(0xFF2A261F),
    surfaceContainerHigh = Color(0xFF353027),
    surfaceContainerHighest = Color(0xFF403A2F),
    outline = Color(0xFF5A5244),
    outlineVariant = Color(0xFF353027)
)

fun paletteSwatchColor(palette: AppStylePalette): Color = when (palette) {
    AppStylePalette.CRIMSON_EDITORIAL -> VermilionPrimary
    AppStylePalette.ROYAL_INDIGO -> IndigoPrimary
    AppStylePalette.EMERALD_ATELIER -> EmeraldPrimary
    AppStylePalette.OBSIDIAN_GOLD -> GoldPrimary
}

fun paletteAccentColor(palette: AppStylePalette): Color = when (palette) {
    AppStylePalette.CRIMSON_EDITORIAL -> SlateTealSecondary
    AppStylePalette.ROYAL_INDIGO -> IndigoSecondary
    AppStylePalette.EMERALD_ATELIER -> EmeraldSecondary
    AppStylePalette.OBSIDIAN_GOLD -> GoldSecondary
}

val FolioShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

@Composable
fun MasterPdfTheme(
    settings: AppearanceSettings = AppearanceSettings(),
    content: @Composable () -> Unit
) {
    val isDark = when (settings.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val colorScheme: ColorScheme = when (settings.stylePalette) {
        AppStylePalette.CRIMSON_EDITORIAL -> if (isDark) crimsonDark() else crimsonLight()
        AppStylePalette.ROYAL_INDIGO -> if (isDark) royalIndigoDark() else royalIndigoLight()
        AppStylePalette.EMERALD_ATELIER -> if (isDark) emeraldDark() else emeraldLight()
        AppStylePalette.OBSIDIAN_GOLD -> if (isDark) obsidianGoldDark() else obsidianGoldLight()
    }

    val isArabic = settings.language == AppLanguage.AR
    val layoutDirection = if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
    val strings = stringsFor(settings.language)

    CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection,
        LocalAppStrings provides strings
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = folioTypography(isArabic = isArabic, fontScale = settings.fontScale),
            shapes = FolioShapes,
            content = {
                // Without this, content outside a Surface with a theme color (transparent
                // Scaffold, translucent bars) falls back to black: invisible in dark mode.
                CompositionLocalProvider(
                    LocalContentColor provides colorScheme.onBackground,
                    content = content
                )
            }
        )
    }
}
