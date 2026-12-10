package voice.features.readLog

import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import coil3.compose.AsyncImage
import voice.core.ui.R as UiR

private val CoverShape = RoundedCornerShape(percent = 12)

@Composable
internal fun BookCover(
  cover: String?,
  modifier: Modifier = Modifier,
) {
  AsyncImage(
    model = cover,
    placeholder = ColorPainter(MaterialTheme.colorScheme.surfaceContainerHighest),
    error = painterResource(UiR.drawable.album_art),
    fallback = painterResource(UiR.drawable.album_art),
    contentScale = ContentScale.Crop,
    contentDescription = null,
    modifier = modifier.aspectRatio(2F / 3F).clip(CoverShape),
  )
}
