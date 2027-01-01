package haus.media.ui.theme

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme as TvTheme

internal val Navy = Color(0xff0b1320)
internal val Panel = Color(0xff131f30)
internal val Steel = Color(0xff7ca9d1)
internal val Slate = Color(0xff1c2d42)
internal val Cloud = Color(0xffe8eff7)
internal val Muted = Color(0xff9aadc2)
internal val Ice = Color(0xffa9cdee)
internal val MobileMargin = 16.dp
internal val MobileGap = 12.dp
internal val LocalIsTv = staticCompositionLocalOf { false }

// Sheets open in their own window, which otherwise picks system bar icon colors from the device theme.
@OptIn(ExperimentalMaterial3Api::class)
internal val SheetProperties =
    ModalBottomSheetProperties(isAppearanceLightStatusBars = false, isAppearanceLightNavigationBars = false)

private val mobileColorScheme =
    darkColorScheme(
        primary = Steel,
        onPrimary = Navy,
        primaryContainer = Slate,
        onPrimaryContainer = Ice,
        secondary = Ice,
        onSecondary = Navy,
        secondaryContainer = Slate,
        onSecondaryContainer = Ice,
        tertiary = Ice,
        onTertiary = Navy,
        tertiaryContainer = Slate,
        onTertiaryContainer = Ice,
        background = Navy,
        onBackground = Cloud,
        surface = Navy,
        onSurface = Cloud,
        surfaceVariant = Panel,
        onSurfaceVariant = Muted,
        surfaceContainer = Panel,
        surfaceContainerLow = Panel,
        surfaceContainerHigh = Slate,
        surfaceContainerHighest = Slate,
        outline = Color(0xff7188a1),
        outlineVariant = Color(0xff465e78),
        inverseSurface = Cloud,
        inverseOnSurface = Navy,
        inversePrimary = Slate,
    )

private val tvColorScheme =
    androidx.tv.material3.darkColorScheme(
        primary = Steel,
        onPrimary = Navy,
        primaryContainer = Slate,
        onPrimaryContainer = Ice,
        secondary = Ice,
        onSecondary = Navy,
        secondaryContainer = Slate,
        onSecondaryContainer = Ice,
        background = Navy,
        onBackground = Cloud,
        surface = Navy,
        onSurface = Cloud,
        surfaceVariant = Panel,
        onSurfaceVariant = Muted,
        inverseOnSurface = Navy,
        border = Ice,
    )

@Composable
internal fun HausTheme(
    isTv: Boolean,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalIsTv provides isTv) {
        if (isTv) {
            TvTheme(colorScheme = tvColorScheme, content = content)
        } else {
            MaterialTheme(colorScheme = mobileColorScheme, content = content)
        }
    }
}
