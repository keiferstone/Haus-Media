package haus.media.platform

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import haus.media.model.Title
import java.io.File

internal fun vlcViewIntent(
    context: Context,
    title: Title,
    mediaUri: Uri,
): Intent {
    val sharedUri =
        when (mediaUri.scheme) {
            "file" -> FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(requireNotNull(mediaUri.path)))
            "http", "https" -> mediaUri
            else -> throw IllegalArgumentException("Unsupported media URI")
        }
    return Intent(Intent.ACTION_VIEW).apply {
        setPackage("org.videolan.vlc")
        setDataAndType(sharedUri, if (title.isAudio) "audio/*" else "video/*")
        putExtra("title", title.name)
        if (sharedUri.scheme == "content") addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
