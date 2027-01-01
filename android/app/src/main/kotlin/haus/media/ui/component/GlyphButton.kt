package haus.media.ui.component

import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import haus.media.ui.theme.Cloud
import haus.media.ui.theme.Ice
import haus.media.ui.theme.LocalIsTv
import haus.media.ui.theme.Navy
import haus.media.ui.theme.Panel
import haus.media.ui.theme.Slate
import haus.media.ui.theme.Steel

@Composable
internal fun GlyphButton(
    iconResId: Int,
    contentDescription: String,
    modifier: Modifier = Modifier,
    isPrimary: Boolean = false,
    color: Color = Cloud,
    onClick: () -> Unit,
) {
    val buttonModifier = modifier.size(if (isPrimary) 64.dp else 48.dp)
    if (LocalIsTv.current) {
        var isFocused by remember { mutableStateOf(false) }
        androidx.tv.material3.IconButton(
            onClick = onClick,
            modifier = buttonModifier.onFocusChanged { isFocused = it.isFocused },
            colors =
                androidx.tv.material3.IconButtonDefaults.colors(
                    containerColor = if (isPrimary) Slate else Panel,
                    focusedContainerColor = Ice,
                ),
        ) {
            Symbol(
                iconResId = iconResId,
                contentDescription = contentDescription,
                color =
                    if (isFocused) {
                        Navy
                    } else if (isPrimary) {
                        Steel
                    } else {
                        color
                    },
            )
        }
    } else if (isPrimary) {
        FilledIconButton(onClick = onClick, modifier = buttonModifier) {
            Symbol(iconResId = iconResId, contentDescription = contentDescription, color = Navy, sizeDp = 30)
        }
    } else {
        IconButton(onClick = onClick, modifier = buttonModifier) {
            Symbol(iconResId = iconResId, contentDescription = contentDescription, color = color)
        }
    }
}
