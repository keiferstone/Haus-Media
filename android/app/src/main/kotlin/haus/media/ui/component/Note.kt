package haus.media.ui.component

import androidx.compose.runtime.Composable
import haus.media.ui.theme.Muted

@Composable
internal fun Note(text: String) {
    if (text.isNotBlank()) Label(text, color = Muted, fontSizeSp = 15)
}
