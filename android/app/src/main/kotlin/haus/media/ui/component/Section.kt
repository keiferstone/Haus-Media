package haus.media.ui.component

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import haus.media.ui.theme.Steel

@Composable
internal fun Section(text: String) = Label(text, Modifier.padding(top = 8.dp), Steel, fontSizeSp = 18, isBold = true)
