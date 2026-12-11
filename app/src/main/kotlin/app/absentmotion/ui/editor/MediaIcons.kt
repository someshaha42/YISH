package app.absentmotion.ui.editor

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import app.absentmotion.R
import app.absentmotion.ui.theme.Am

@Composable
internal fun MediaGridIcon(modifier: Modifier = Modifier) {
    Icon(
        painter = painterResource(R.drawable.ic_media_grid),
        contentDescription = null,
        modifier = modifier,
        tint = Am.OnDark,
    )
}

@Composable
internal fun MediaAlbumArrow(modifier: Modifier = Modifier) {
    Icon(
        painter = painterResource(R.drawable.ic_media_album_arrow),
        contentDescription = null,
        modifier = modifier,
        tint = Color.White.copy(alpha = 0.25f),
    )
}

@Composable
internal fun MediaPlayIcon(modifier: Modifier = Modifier) {
    Icon(
        painter = painterResource(R.drawable.ic_media_play),
        contentDescription = null,
        modifier = modifier,
        tint = Color.White,
    )
}
