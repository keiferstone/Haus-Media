package haus.media.ui.component

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import haus.media.ui.theme.Cloud
import haus.media.ui.theme.LocalIsTv

@Composable
internal fun Label(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Cloud,
    fontSizeSp: Int = 16,
    isBold: Boolean = false,
    maxLines: Int = Int.MAX_VALUE,
) {
    val fontWeight = if (isBold) FontWeight.SemiBold else FontWeight.Normal
    if (LocalIsTv.current) {
        androidx.tv.material3.Text(
            text = text,
            modifier = modifier,
            color = color,
            fontSize = fontSizeSp.sp,
            fontWeight = fontWeight,
            lineHeight = (fontSizeSp + 6).sp,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    } else {
        Text(
            text = text,
            modifier = modifier,
            color = color,
            fontSize = fontSizeSp.sp,
            fontWeight = fontWeight,
            lineHeight = (fontSizeSp + 6).sp,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
