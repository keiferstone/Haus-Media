package haus.media.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import haus.media.R
import haus.media.ui.theme.Steel

@Composable
internal fun Brand() = Label(stringResource(R.string.brand_full), color = Steel, fontSizeSp = 14, isBold = true)
