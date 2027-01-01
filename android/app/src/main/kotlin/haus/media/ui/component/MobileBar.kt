package haus.media.ui.component

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import haus.media.ui.theme.Navy

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MobileBar(
    title: @Composable () -> Unit,
    navigation: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
) {
    // HausApp already applies the system insets.
    TopAppBar(
        title = title,
        navigationIcon = navigation,
        actions = actions,
        windowInsets = WindowInsets(0),
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Navy),
    )
}
