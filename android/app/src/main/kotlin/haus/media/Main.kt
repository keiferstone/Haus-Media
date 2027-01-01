package haus.media

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.delay

class Main : ComponentActivity() {
    private val model by viewModels<HausModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        val tv = resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION
        setContent { HausTheme(tv) { HausApp(model) } }
    }

    override fun onResume() {
        super.onResume()
        model.resume()
    }

    override fun onPause() {
        model.pause()
        super.onPause()
    }
}

@Composable
internal fun HausApp(model: HausModel) {
    val tv = IsTV.current
    val snacks = remember { SnackbarHostState() }
    var message by remember { mutableStateOf("") }
    LaunchedEffect(model) {
        model.messages.collect {
            if (tv) {
                message = it
                delay(3500)
                message = ""
            } else {
                snacks.showSnackbar(it)
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Navy).windowInsetsPadding(WindowInsets.safeDrawing)) {
        key(model.base) {
            val player = model.player
            val grid = rememberLazyGridState()
            val nav = rememberNavController()
            val back: () -> Unit = { nav.popBackStack() }
            val catalog by model.state.collectAsStateWithLifecycle()
            if (player != null) {
                BackHandler { model.closePlayer() }
                PlayerScreen(player)
            } else {
                NavHost(
                    nav,
                    startDestination = if (model.base.isEmpty()) "connect" else "library",
                    modifier = if (tv) Modifier.padding(horizontal = 36.dp, vertical = 20.dp) else Modifier,
                ) {
                    composable("connect") { Connect(model, { nav.navigate("privacy") }, back) }
                    composable("library") {
                        var detailsId by rememberSaveable { mutableStateOf<String?>(null) }
                        LibraryScreen(model, catalog, grid, { nav.navigate("settings") }) {
                            detailsId = it.id
                        }
                        catalog.titles.firstOrNull { it.id == detailsId }?.let { title ->
                            DetailsSheet(model, title) { detailsId = null }
                        }
                    }
                    composable("settings") {
                        Settings(model, back, { nav.navigate(it) })
                    }
                    composable("privacy") {
                        Page("Privacy policy", back) {
                            model.privacy.trim().split("\n\n").forEach {
                                Label(it, Modifier.then(if (tv) Modifier.focusable() else Modifier), color = Muted)
                            }
                        }
                    }
                    composable("metadata") { MetadataSettings(model, back) }
                }
            }
            if (model.picker && !tv) CastSheet(model)
            val conflict = model.conflicts.firstOrNull()
            if (conflict != null && player == null) ConflictDialog(model, conflict)
        }
        if (tv) {
            if (message.isNotEmpty()) {
                Label(
                    message,
                    Modifier
                        .align(Alignment.BottomCenter)
                        .background(Panel, RoundedCornerShape(16.dp))
                        .padding(16.dp),
                )
            }
        } else {
            SnackbarHost(snacks, Modifier.align(Alignment.BottomCenter).padding(12.dp))
        }
    }
}

@Composable
private fun ConflictDialog(
    model: HausModel,
    conflict: Conflict,
) {
    val focus = remember { FocusRequester() }
    val tv = IsTV.current
    AlertDialog(
        onDismissRequest = model::postponeConflict,
        containerColor = Panel,
        title = { Text("Which progress should be kept?") },
        text = {
            Text(
                "${conflict.local.name}\n\nThis device: ${clock(conflict.local.position)}\n" +
                    "Server: ${clock(conflict.server.position)}",
            )
        },
        confirmButton = {
            Action("Keep this device", Modifier.focusRequester(focus), primary = true) { model.resolve(keepDevice = true) }
            if (tv) LaunchedEffect(conflict) { focus.requestFocus() }
        },
        dismissButton = { Action("Keep server", secondaryColor = Slate) { model.resolve(keepDevice = false) } },
    )
}

@Composable
private fun Connect(
    model: HausModel,
    privacy: () -> Unit,
    back: () -> Unit,
) {
    val context = LocalContext.current
    val tv = IsTV.current
    var address by rememberSaveable { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    BackHandler(address.isNotEmpty()) { address = "" }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .widthIn(max = 540.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (tv) 26.dp else MobileMargin, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(if (tv) 14.dp else MobileGap),
        ) {
            Brand()
            if (address.isEmpty()) {
                val flow = remember(attempt) { discover(context.applicationContext) }
                val nearby by flow.collectAsStateWithLifecycle(Discovery(), minActiveState = Lifecycle.State.RESUMED)
                Label("Connect your library", size = 28, bold = true)
                Label("Choose your server on a trusted home network. HTTP connections are unencrypted.", color = Muted)
                Label(stringResource(nearby.status), color = Steel, size = 15)
                nearby.servers.forEach { server ->
                    Action("${server.label}  ·  ${server.address}", Modifier.fillMaxWidth(), primary = true) {
                        if (model.base.startsWith("http://${server.address}/device/")) {
                            back()
                        } else {
                            address = server.address
                        }
                    }
                }
                Action("Search again", Modifier.fillMaxWidth()) { attempt++ }
                if (model.base.isEmpty()) {
                    val downloads by model.downloads.collectAsStateWithLifecycle()
                    if (downloads.values.any { it.done }) {
                        Action("Downloaded media", Modifier.fillMaxWidth()) { model.switchLibrary(DOWNLOADS) }
                    }
                    Action("Explore sample library", Modifier.fillMaxWidth()) { model.switchLibrary(SAMPLE) }
                } else {
                    Action("Cancel", Modifier.fillMaxWidth(), onClick = back)
                }
                Action("Privacy policy", Modifier.fillMaxWidth(), onClick = privacy)
            } else {
                var state by remember(address) { mutableStateOf("connecting") }
                val url = "http://$address/"
                LaunchedEffect(address) { model.requestAccess(address, tv) { state = it } }
                val (heading, text) =
                    when (state) {
                        "pending" -> stringResource(R.string.approval_title) to stringResource(R.string.approval_message, Build.MODEL, url)
                        "setup" -> stringResource(R.string.setup_title) to stringResource(R.string.setup_message, url)
                        "denied" -> stringResource(R.string.denied_title) to stringResource(R.string.denied_message)
                        "expired" -> stringResource(R.string.expired_title) to stringResource(R.string.expired_message)
                        "error" -> stringResource(R.string.connection_failed) to stringResource(R.string.connection_help)
                        else -> "Connecting…" to "Checking server access…"
                    }
                Label(heading, size = 26, bold = true)
                Label(address, color = Steel)
                Label(text, color = Muted)
                if (!tv && (state == "pending" || state == "setup")) {
                    Action("Open dashboard", Modifier.fillMaxWidth(), primary = true) {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                            .onFailure { model.notifyUser("Open $url in a browser.") }
                    }
                }
                Action("Back to servers", Modifier.fillMaxWidth()) { address = "" }
            }
        }
    }
}
