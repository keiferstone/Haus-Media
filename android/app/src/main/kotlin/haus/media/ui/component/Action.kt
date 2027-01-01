package haus.media.ui.component

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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
internal fun Action(
    label: String,
    modifier: Modifier = Modifier,
    isPrimary: Boolean = false,
    isEnabled: Boolean = true,
    secondaryColor: Color = Panel,
    onClick: () -> Unit,
) {
    if (LocalIsTv.current) {
        androidx.tv.material3.Button(
            onClick = onClick,
            modifier = modifier,
            enabled = isEnabled,
            colors =
                androidx.tv.material3.ButtonDefaults.colors(
                    containerColor = if (isPrimary) Slate else secondaryColor,
                    contentColor = if (isPrimary) Steel else Cloud,
                    focusedContainerColor = Ice,
                    focusedContentColor = Navy,
                ),
        ) { androidx.tv.material3.Text(label) }
    } else if (isPrimary) {
        Button(onClick = onClick, modifier = modifier.heightIn(min = 48.dp), enabled = isEnabled) { Text(label) }
    } else {
        FilledTonalButton(
            onClick = onClick,
            modifier = modifier.heightIn(min = 48.dp),
            enabled = isEnabled,
            colors = ButtonDefaults.filledTonalButtonColors(containerColor = secondaryColor, contentColor = Cloud),
        ) { Text(label) }
    }
}
