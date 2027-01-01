package haus.media

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.MaterialTheme as TvTheme

internal val Navy = Color(0xff0b1320)
internal val Panel = Color(0xff131f30)
internal val Steel = Color(0xff7ca9d1)
internal val Slate = Color(0xff1c2d42)
internal val Cloud = Color(0xffe8eff7)
internal val Muted = Color(0xff9aadc2)
internal val Ice = Color(0xffa9cdee)
internal val MobileMargin = 16.dp
internal val MobileGap = 12.dp
internal val IsTV = staticCompositionLocalOf { false }

// Sheets open in their own window, which otherwise picks system bar icon colors from the device theme.
@OptIn(ExperimentalMaterial3Api::class)
internal val SheetProperties =
    ModalBottomSheetProperties(isAppearanceLightStatusBars = false, isAppearanceLightNavigationBars = false)

private val mobile =
    darkColorScheme(
        primary = Steel,
        onPrimary = Navy,
        primaryContainer = Slate,
        onPrimaryContainer = Ice,
        secondary = Ice,
        onSecondary = Navy,
        secondaryContainer = Slate,
        onSecondaryContainer = Ice,
        tertiary = Ice,
        onTertiary = Navy,
        tertiaryContainer = Slate,
        onTertiaryContainer = Ice,
        background = Navy,
        onBackground = Cloud,
        surface = Navy,
        onSurface = Cloud,
        surfaceVariant = Panel,
        onSurfaceVariant = Muted,
        surfaceContainer = Panel,
        surfaceContainerLow = Panel,
        surfaceContainerHigh = Slate,
        surfaceContainerHighest = Slate,
        outline = Color(0xff7188a1),
        outlineVariant = Color(0xff465e78),
        inverseSurface = Cloud,
        inverseOnSurface = Navy,
        inversePrimary = Slate,
    )

@Composable
internal fun HausTheme(
    tv: Boolean,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(IsTV provides tv) {
        if (tv) {
            TvTheme(
                colorScheme =
                    androidx.tv.material3.darkColorScheme(
                        primary = Steel,
                        onPrimary = Navy,
                        primaryContainer = Slate,
                        onPrimaryContainer = Ice,
                        secondary = Ice,
                        onSecondary = Navy,
                        secondaryContainer = Slate,
                        onSecondaryContainer = Ice,
                        background = Navy,
                        onBackground = Cloud,
                        surface = Navy,
                        onSurface = Cloud,
                        surfaceVariant = Panel,
                        onSurfaceVariant = Muted,
                        inverseOnSurface = Navy,
                        border = Ice,
                    ),
                content = content,
            )
        } else {
            MaterialTheme(colorScheme = mobile, content = content)
        }
    }
}

@Composable
internal fun Label(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Cloud,
    size: Int = 16,
    bold: Boolean = false,
    lines: Int = Int.MAX_VALUE,
) {
    val weight = if (bold) FontWeight.SemiBold else FontWeight.Normal
    if (IsTV.current) {
        androidx.tv.material3.Text(
            text,
            modifier,
            color,
            fontSize = size.sp,
            fontWeight = weight,
            lineHeight = (size + 6).sp,
            maxLines = lines,
            overflow = TextOverflow.Ellipsis,
        )
    } else {
        Text(
            text,
            modifier,
            color,
            fontSize = size.sp,
            fontWeight = weight,
            lineHeight = (size + 6).sp,
            maxLines = lines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun Brand() = Label("H A U S    /    M E D I A", color = Steel, size = 14, bold = true)

@Composable
internal fun Action(
    label: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    secondaryColor: Color = Panel,
    onClick: () -> Unit,
) {
    if (IsTV.current) {
        androidx.tv.material3.Button(
            onClick,
            modifier,
            enabled = enabled,
            colors =
                androidx.tv.material3.ButtonDefaults.colors(
                    containerColor = if (primary) Slate else secondaryColor,
                    contentColor = if (primary) Steel else Cloud,
                    focusedContainerColor = Ice,
                    focusedContentColor = Navy,
                ),
        ) { androidx.tv.material3.Text(label) }
    } else if (primary) {
        Button(onClick, modifier.heightIn(min = 48.dp), enabled = enabled) { Text(label) }
    } else {
        FilledTonalButton(
            onClick,
            modifier.heightIn(min = 48.dp),
            enabled = enabled,
            colors = ButtonDefaults.filledTonalButtonColors(containerColor = secondaryColor, contentColor = Cloud),
        ) { Text(label) }
    }
}

@Composable
internal fun Symbol(
    id: Int,
    description: String?,
    color: Color = Cloud,
    size: Int = 24,
) {
    if (IsTV.current) {
        androidx.tv.material3.Icon(painterResource(id), description, Modifier.size(size.dp), tint = color)
    } else {
        Icon(painterResource(id), description, Modifier.size(size.dp), tint = color)
    }
}

@Composable
internal fun GlyphButton(
    id: Int,
    description: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    color: Color = Cloud,
    onClick: () -> Unit,
) {
    val button = modifier.size(if (primary) 64.dp else 48.dp)
    if (IsTV.current) {
        var focused by remember { mutableStateOf(false) }
        androidx.tv.material3.IconButton(
            onClick,
            button.onFocusChanged { focused = it.isFocused },
            colors =
                androidx.tv.material3.IconButtonDefaults.colors(
                    containerColor = if (primary) Slate else Panel,
                    focusedContainerColor = Ice,
                ),
        ) {
            Symbol(
                id,
                description,
                if (focused) {
                    Navy
                } else if (primary) {
                    Steel
                } else {
                    color
                },
            )
        }
    } else if (primary) {
        FilledIconButton(onClick, button) { Symbol(id, description, Navy, 30) }
    } else {
        IconButton(onClick, button) { Symbol(id, description, color) }
    }
}

@Composable
internal fun Input(
    value: String,
    hint: String,
    search: Boolean = false,
    onChange: (String) -> Unit,
) {
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val options = KeyboardOptions(imeAction = if (search) ImeAction.Search else ImeAction.Done)
    val actions = KeyboardActions(onSearch = { focus.clearFocus() }, onDone = { focus.clearFocus() })
    val shape = RoundedCornerShape(if (search) 32.dp else 16.dp)
    if (!IsTV.current) {
        OutlinedTextField(
            value,
            onChange,
            Modifier.fillMaxWidth(),
            singleLine = true,
            shape = shape,
            label = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = if (search) ({ Symbol(R.drawable.ic_search, null, Muted) }) else null,
            trailingIcon = if (value.isNotEmpty()) ({ GlyphButton(R.drawable.ic_close, "Clear") { onChange("") } }) else null,
            keyboardOptions = options,
            keyboardActions = actions,
        )
    } else {
        var focused by remember { mutableStateOf(false) }
        Row(
            Modifier
                .fillMaxWidth()
                .background(Panel, shape)
                .border(2.dp, if (focused) Ice else Color.Transparent, shape)
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (search) Symbol(R.drawable.ic_search, null, Muted)
            BasicTextField(
                value,
                onChange,
                Modifier.weight(1f).onFocusChanged { focused = it.isFocused }.padding(12.dp),
                singleLine = true,
                keyboardActions = actions,
                keyboardOptions = options,
                cursorBrush = SolidColor(Steel),
                textStyle = TvTheme.typography.bodyLarge.copy(color = Cloud),
                decorationBox = { field ->
                    Box {
                        if (value.isEmpty()) Label(hint, color = Muted)
                        field()
                    }
                },
            )
            if (value.isNotEmpty()) GlyphButton(R.drawable.ic_close, "Clear") { onChange("") }
        }
    }
}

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

@Composable
internal fun Page(
    title: String,
    back: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tv = IsTV.current
    Column(Modifier.fillMaxSize().padding(horizontal = if (tv) 48.dp else 0.dp)) {
        if (tv) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlyphButton(R.drawable.ic_arrow_back, "Back", onClick = back)
                Label(title, size = 24, bold = true, lines = 2)
            }
        } else {
            MobileBar(
                title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                navigation = { GlyphButton(R.drawable.ic_arrow_back, "Back", onClick = back) },
            )
        }
        Column(
            Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = 740.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    horizontal = if (tv) 8.dp else MobileMargin,
                    vertical = if (tv) 18.dp else MobileGap,
                ),
            verticalArrangement = Arrangement.spacedBy(if (tv) 14.dp else MobileGap),
            content = content,
        )
    }
}

@Composable
internal fun Confirm(
    title: String,
    body: String,
    action: String,
    cancel: () -> Unit,
    accept: () -> Unit,
) {
    if (IsTV.current) {
        Dialog(cancel) {
            Column(
                Modifier.background(Panel, RoundedCornerShape(24.dp)).padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Label(title, size = 22, bold = true)
                Label(body, color = Muted)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Action("Cancel", onClick = cancel)
                    Action(action, onClick = accept)
                }
            }
        }
    } else {
        AlertDialog(
            onDismissRequest = cancel,
            title = { Text(title) },
            text = { Text(body) },
            dismissButton = { TextButton(cancel) { Text("Cancel") } },
            confirmButton = { TextButton(accept) { Text(action) } },
        )
    }
}
