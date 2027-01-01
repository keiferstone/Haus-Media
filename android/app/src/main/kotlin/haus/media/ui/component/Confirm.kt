package haus.media.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import haus.media.R
import haus.media.ui.theme.LocalIsTv
import haus.media.ui.theme.Muted
import haus.media.ui.theme.Panel

@Composable
internal fun Confirm(
    title: String,
    body: String,
    confirmLabel: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val cancelLabel = stringResource(R.string.action_cancel)
    if (LocalIsTv.current) {
        Dialog(onCancel) {
            Column(
                Modifier.background(Panel, RoundedCornerShape(24.dp)).padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Label(title, fontSizeSp = 22, isBold = true)
                Label(body, color = Muted)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Action(cancelLabel, onClick = onCancel)
                    Action(confirmLabel, onClick = onConfirm)
                }
            }
        }
    } else {
        AlertDialog(
            onDismissRequest = onCancel,
            title = { Text(title) },
            text = { Text(body) },
            dismissButton = { TextButton(onCancel) { Text(cancelLabel) } },
            confirmButton = { TextButton(onConfirm) { Text(confirmLabel) } },
        )
    }
}
