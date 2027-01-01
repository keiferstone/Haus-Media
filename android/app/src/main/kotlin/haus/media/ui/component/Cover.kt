package haus.media.ui.component

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import haus.media.HausAndroidViewModel
import haus.media.R
import haus.media.model.Title
import haus.media.ui.theme.Ice
import haus.media.ui.theme.Navy
import haus.media.ui.theme.Steel
import java.util.Locale

@Composable
internal fun Cover(
    viewModel: HausAndroidViewModel,
    title: Title,
    modifier: Modifier,
) {
    val libraryEndpoint = viewModel.libraryEndpoint
    val artworkBitmap by produceState<ImageBitmap?>(null, libraryEndpoint, title.id, title.artworkPath) {
        value = null
        if (libraryEndpoint.isNotBlank()) {
            value = viewModel.libraryRepository.loadArtwork(libraryEndpoint, title)?.asImageBitmap()
        }
    }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(Navy), contentAlignment = Alignment.Center) {
        val loadedBitmap = artworkBitmap
        if (loadedBitmap != null) {
            Image(
                bitmap = loadedBitmap,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = if (viewModel.isSampleLibrary) ContentScale.Crop else ContentScale.Fit,
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val accentColor = if (title.isAudio) Ice else Steel
                Symbol(
                    iconResId = if (title.isAudio) R.drawable.ic_music else R.drawable.ic_movie,
                    contentDescription = null,
                    color = accentColor,
                    sizeDp = 20,
                )
                Label(title.format.uppercase(Locale.ROOT), color = accentColor, fontSizeSp = 13, isBold = true)
            }
        }
    }
}
