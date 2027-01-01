package haus.media.ui.component

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import haus.media.ui.theme.Cloud
import haus.media.ui.theme.LocalIsTv

@Composable
internal fun Symbol(
    iconResId: Int,
    contentDescription: String?,
    color: Color = Cloud,
    sizeDp: Int = 24,
) {
    if (LocalIsTv.current) {
        androidx.tv.material3.Icon(painterResource(iconResId), contentDescription, Modifier.size(sizeDp.dp), tint = color)
    } else {
        Icon(painterResource(iconResId), contentDescription, Modifier.size(sizeDp.dp), tint = color)
    }
}
