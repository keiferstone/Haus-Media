package haus.media.ui.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import haus.media.R
import haus.media.ui.theme.LocalIsTv
import haus.media.ui.theme.MobileGap
import haus.media.ui.theme.MobileMargin
import haus.media.ui.theme.Navy

@Composable
internal fun Page(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val isTv = LocalIsTv.current
    val backLabel = stringResource(R.string.action_back)
    Scaffold(
        modifier = Modifier.fillMaxSize().padding(horizontal = if (isTv) 48.dp else 0.dp),
        containerColor = Navy,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            if (isTv) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    GlyphButton(R.drawable.ic_arrow_back, backLabel, onClick = onBack)
                    Label(title, fontSizeSp = 24, isBold = true, maxLines = 2)
                }
            } else {
                MobileBar(
                    title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    navigation = { GlyphButton(R.drawable.ic_arrow_back, backLabel, onClick = onBack) },
                )
            }
        },
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding)) {
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = 740.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        horizontal = if (isTv) 8.dp else MobileMargin,
                        vertical = if (isTv) 18.dp else MobileGap,
                    ),
                verticalArrangement = Arrangement.spacedBy(if (isTv) 14.dp else MobileGap),
                content = content,
            )
        }
    }
}
