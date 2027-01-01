package haus.media.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import haus.media.R
import haus.media.ui.theme.Cloud
import haus.media.ui.theme.Ice
import haus.media.ui.theme.LocalIsTv
import haus.media.ui.theme.Muted
import haus.media.ui.theme.Panel
import haus.media.ui.theme.Steel
import androidx.tv.material3.MaterialTheme as TvTheme

@Composable
internal fun Input(
    value: String,
    hint: String,
    isSearch: Boolean = false,
    onValueChange: (String) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val clearLabel = stringResource(R.string.action_clear)
    val keyboardOptions = KeyboardOptions(imeAction = if (isSearch) ImeAction.Search else ImeAction.Done)
    val keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }, onDone = { focusManager.clearFocus() })
    val fieldShape = RoundedCornerShape(if (isSearch) 32.dp else 16.dp)
    if (!LocalIsTv.current) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = fieldShape,
            label = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = if (isSearch) ({ Symbol(R.drawable.ic_search, null, Muted) }) else null,
            trailingIcon = if (value.isNotEmpty()) ({ GlyphButton(R.drawable.ic_close, clearLabel) { onValueChange("") } }) else null,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
        )
    } else {
        var isFocused by remember { mutableStateOf(false) }
        Row(
            Modifier
                .fillMaxWidth()
                .background(Panel, fieldShape)
                .border(2.dp, if (isFocused) Ice else Color.Transparent, fieldShape)
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isSearch) Symbol(R.drawable.ic_search, null, Muted)
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.weight(1f).onFocusChanged { isFocused = it.isFocused }.padding(12.dp),
                singleLine = true,
                keyboardActions = keyboardActions,
                keyboardOptions = keyboardOptions,
                cursorBrush = SolidColor(Steel),
                textStyle = TvTheme.typography.bodyLarge.copy(color = Cloud),
                decorationBox = { innerTextField ->
                    Box {
                        if (value.isEmpty()) Label(hint, color = Muted)
                        innerTextField()
                    }
                },
            )
            if (value.isNotEmpty()) GlyphButton(R.drawable.ic_close, clearLabel) { onValueChange("") }
        }
    }
}
