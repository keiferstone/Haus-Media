package haus.media

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

@Composable
internal fun Settings(
    model: HausModel,
    back: () -> Unit,
    navigate: (String) -> Unit,
) {
    var forget by remember { mutableStateOf(false) }
    Page(if (model.sample) "Sample library" else "Settings", back) {
        if (model.sample) {
            Label(
                "These silent animations and their bookmarks stay on this device. Connect your own server to sync playback and manage metadata.",
                color = Muted,
            )
            Action("Exit sample", Modifier.fillMaxWidth()) { model.switchLibrary("") }
        } else {
            Section("Library")
            Action("Library metadata", Modifier.fillMaxWidth()) { navigate("metadata") }
            Action("Refresh library", Modifier.fillMaxWidth()) {
                model.refresh()
                back()
            }
            Section("Server")
            Label(model.base.substringBefore("/device/"), color = Muted)
            Action("Server connection", Modifier.fillMaxWidth()) { navigate("connect") }
            Action("Forget server", Modifier.fillMaxWidth()) { forget = true }
        }
        Section("About")
        Action("Privacy policy", Modifier.fillMaxWidth()) { navigate("privacy") }
    }
    if (forget) {
        Confirm(
            "Forget server?",
            "Remove the saved address and device credential from this device. Finished downloads and shared progress are kept.",
            "Forget",
            { forget = false },
            { model.switchLibrary("") },
        )
    }
}

@Composable
private fun Section(text: String) = Label(text, Modifier.padding(top = 8.dp), Steel, 18, true)

@Composable
private fun Note(text: String) {
    if (text.isNotBlank()) Label(text, color = Muted, size = 15)
}

@Composable
private fun Option(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    change: (Boolean) -> Unit,
) {
    val tv = IsTV.current
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (focused) Slate else Panel)
            .border(2.dp, if (focused) Ice else Color.Transparent, RoundedCornerShape(14.dp))
            .onFocusChanged { focused = it.isFocused }
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = change)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label(label, Modifier.weight(1f).padding(end = 12.dp), if (enabled) Cloud else Muted)
        if (tv) {
            androidx.tv.material3.Switch(checked, null, enabled = enabled)
        } else {
            Switch(checked, null, enabled = enabled)
        }
    }
}

@Composable
internal fun MetadataSettings(
    model: HausModel,
    back: () -> Unit,
) {
    val base = model.base
    var settings by remember { mutableStateOf<JSONObject?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(base) {
        try {
            settings = model.library.settings(base)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    Page("Library metadata", back) {
        val data = settings
        if (data == null) {
            Note(if (failed) "Metadata settings unavailable. Check the server version and connection." else "Loading settings…")
            return@Page
        }
        val options =
            remember(data) {
                mutableStateMapOf<String, Boolean>().apply {
                    for (field in listOf("Embedded", "LocalArt", "Frames", "Online", "Downloads", "Automatic")) {
                        put(field, data.optBoolean(field))
                    }
                }
            }
        var clear by remember { mutableStateOf(false) }

        fun save(flag: String? = null) {
            val body = JSONObject(data.toString())
            options.forEach { (key, value) -> body.put(key, value) }
            if (flag != null) body.put(flag, true)
            model.update("settings", body, "Settings saved. Refresh the library as indexing progresses.", back)
        }
        Note("These settings apply to everyone on this server. Hold a title to see details or correct a match.")
        Note((if (data.optBoolean("Busy")) "Indexing · " else "Last scan · ") + data.optInt("Processed") + " files processed")
        if (!data.optBoolean("FFmpeg") || !data.optBoolean("Probe")) Note("Install FFmpeg and FFprobe on Ubuntu for artwork and file tags.")
        Section("Local files")
        Option("Read embedded tags and NFO files", options.getValue("Embedded")) { options["Embedded"] = it }
        Option("Use local and embedded artwork", options.getValue("LocalArt")) { options["LocalArt"] = it }
        Option("Generate video thumbnails", options.getValue("Frames")) { options["Frames"] = it }
        Section("Online providers")
        Note(
            "Lookups send titles, years, artists, albums or series names to external providers. Names may come from files and folders. Media files and playback history stay on your network.",
        )
        val online = options.getValue("Online")
        Option("Allow online lookups", online) {
            options["Online"] = it
            if (!it) {
                options["Downloads"] = false
                options["Automatic"] = false
            }
        }
        Option("Download missing artwork", options.getValue("Downloads"), online) { options["Downloads"] = it }
        Option("Automatically match music and video", options.getValue("Automatic"), online) { options["Automatic"] = it }
        Note(
            "With automatic matching off, hold a title to request a lookup. Books are always manual. Turning off lookups clears online results and rebuilds local metadata.",
        )
        if (!data.optBoolean("TMDB")) Note("Movies and TV require a TMDB read token on the server.")
        Action("Save", Modifier.fillMaxWidth(), primary = true) { save() }
        Action("Refresh metadata and artwork", Modifier.fillMaxWidth()) { save("Refresh") }
        Action("Clear caches and go offline", Modifier.fillMaxWidth()) { clear = true }
        Section("Credits")
        Note("MusicBrainz · Cover Art Archive · Open Library")
        Image(painterResource(R.drawable.tmdb), "TMDB", Modifier.width(110.dp))
        Note("This product uses the TMDB API but is not endorsed or certified by TMDB.")
        if (clear) {
            Confirm(
                "Clear metadata and artwork?",
                "This turns off online lookups and rebuilds local results. Media and playback progress are preserved.",
                "Clear",
                { clear = false },
                {
                    clear = false
                    save("Clear")
                },
            )
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun DetailsSheet(
    model: HausModel,
    title: Title,
    playback: Playback? = null,
    back: () -> Unit,
) {
    val tv = IsTV.current
    val playFocus = remember { FocusRequester() }
    val saved by model.downloads.collectAsStateWithLifecycle()
    val catalog by model.state.collectAsStateWithLifecycle()
    val online = model.server && !catalog.offline
    var matching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = back,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = tv),
        containerColor = Panel,
        properties = SheetProperties,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (tv) 36.dp else 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Label(title.name, size = 22, bold = true)
            Action(
                if (playback != null && !playback.paused) {
                    "Continue"
                } else if (playback != null || title.position > 0) {
                    "Resume"
                } else {
                    "Play"
                },
                Modifier.fillMaxWidth().focusRequester(playFocus),
                primary = true,
                enabled = playback == null || playback.ready,
            ) {
                back()
                if (playback == null) {
                    model.refresh(title.id)
                } else if (playback.paused) {
                    playback.toggle()
                }
            }
            if ((playback?.position ?: title.position) > 0) {
                Action(
                    "Start from beginning",
                    Modifier.fillMaxWidth(),
                    enabled = playback == null || playback.seekable,
                    secondaryColor = Slate,
                ) {
                    back()
                    if (playback == null) {
                        model.refresh(title.id, restart = true)
                    } else {
                        playback.jump(0)
                        if (playback.paused) playback.toggle()
                    }
                }
            }
            val download = saved[title.id]
            if (download == null) {
                if (online) {
                    Action("Download", Modifier.fillMaxWidth(), secondaryColor = Slate) { model.download(title.id) }
                }
            } else {
                if (download.failed) {
                    Note("Download failed. Check free space and your server.")
                    if (online) {
                        Action("Retry download", Modifier.fillMaxWidth(), secondaryColor = Slate) { model.download(title.id) }
                    }
                } else if (!download.done) {
                    Note("Downloading  ·  ${download.percent}%")
                }
                Action(
                    if (download.done || download.failed) "Remove download" else "Cancel download",
                    Modifier.fillMaxWidth(),
                    secondaryColor = Slate,
                ) { model.removeDownload(title.id) }
            }
            Note(describe(title.artist, title.album, title.year, title.genre))
            if (title.track.isNotEmpty()) Note("Track " + title.track)
            if (title.overview.isNotEmpty()) {
                Label(title.overview, Modifier.then(if (IsTV.current) Modifier.focusable() else Modifier))
            }
            if (title.source.isNotEmpty()) Note("Matched by " + title.source)
            if (online && !matching) {
                Action("Match metadata", Modifier.fillMaxWidth(), secondaryColor = Slate) { matching = true }
            }
            if (matching) {
                Section("Match metadata")
                Note("Enable online lookups under Settings → Library metadata first. Leave blank to use tags and filename.")
                Input(query, if (title.music) "Artist | Album" else "Movie, series or book title") { query = it }
                Action("Look up", Modifier.fillMaxWidth(), primary = true) {
                    model.update("lookup/" + title.id, JSONObject().put("Query", query.trim()), "Lookup queued. Refresh in a moment.", back)
                }
                Note("Local only removes the online match and skips automatic matching for this file.")
                Action("Local only", Modifier.fillMaxWidth(), secondaryColor = Slate) {
                    model.update(
                        "lookup/" + title.id,
                        JSONObject().put("LocalOnly", true),
                        "Restoring local details. Refresh in a moment.",
                        back,
                    )
                }
            }
        }
        if (tv && (playback == null || playback.ready)) LaunchedEffect(title.id, playback?.ready) { playFocus.requestFocus() }
    }
}
