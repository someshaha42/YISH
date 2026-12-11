package app.absentmotion.ui.animation

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.util.LruCache
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

object WebpFrameLruCache {
    private const val MAX_BYTES = 4 * 1024 * 1024
    private val cache = object : LruCache<String, ImageBitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }

    fun get(key: String): ImageBitmap? = cache.get(key)

    fun put(key: String, bitmap: ImageBitmap) {
        cache.put(key, bitmap)
    }

    fun loadFrame(context: Context, assetPath: String): ImageBitmap? {
        cache.get(assetPath)?.let { return it }
        val decoded = runCatching {
            context.assets.open(assetPath).use { input ->
                BitmapFactory.decodeStream(input)?.asImageBitmap()
            }
        }.getOrNull()
        if (decoded != null) cache.put(assetPath, decoded)
        return decoded
    }

    fun clear() {
        cache.evictAll()
    }
}

@Composable
fun AnimatedWebpView(
    assetPath: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    repeatCount: Int = AnimatedImageDrawable.REPEAT_INFINITE,
    playing: Boolean = true,
) {
    val context = LocalContext.current
    val drawable by produceState<AnimatedImageDrawable?>(null, assetPath) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val source = ImageDecoder.createSource(context.assets, assetPath)
                ImageDecoder.decodeDrawable(source) as? AnimatedImageDrawable
            }.getOrNull()
        }
    }

    DisposableEffect(drawable) {
        val current = drawable
        onDispose { current?.stop() }
    }

    Box(
        modifier.then(
            if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription }
            else Modifier,
        ),
    ) {
        val anim = drawable
        if (anim != null) {
            AndroidView(
                factory = { ctx ->
                    ImageView(ctx).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageDrawable(anim)
                    }
                },
                update = { view ->
                    if (view.drawable !== anim) view.setImageDrawable(anim)
                    anim.repeatCount = repeatCount
                    if (playing) {
                        if (!anim.isRunning) anim.start()
                    } else if (anim.isRunning) {
                        anim.stop()
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
fun FrameSequenceWebpView(
    framePaths: List<String>,
    fps: Int = 12,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    playing: Boolean = true,
) {
    val context = LocalContext.current
    val bitmaps by produceState<List<ImageBitmap>>(emptyList(), framePaths) {
        value = withContext(Dispatchers.IO) {
            framePaths.mapNotNull { WebpFrameLruCache.loadFrame(context, it) }
        }
    }
    var index by remember(framePaths) { mutableIntStateOf(0) }

    LaunchedEffect(bitmaps, fps, playing) {
        if (!playing || bitmaps.size <= 1) return@LaunchedEffect
        val stepMs = (1000L / fps.coerceIn(1, 60)).coerceAtLeast(16L)
        while (true) {
            delay(stepMs)
            index = (index + 1) % bitmaps.size
        }
    }

    val current = bitmaps.getOrNull(index % bitmaps.size.coerceAtLeast(1))
    if (current != null) {
        Image(
            bitmap = current,
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = ContentScale.Fit,
        )
    } else {
        Box(modifier)
    }
}

@Composable
fun WebpSolidBackdrop(
    @DrawableRes resId: Int,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.FillBounds,
) {
    Image(
        painter = painterResource(resId),
        contentDescription = null,
        modifier = modifier,
        contentScale = contentScale,
    )
}

@Composable
fun Modifier.webpTiledBackdrop(@DrawableRes resId: Int): Modifier {
    val tile = ImageBitmap.imageResource(resId)
    val brush = remember(tile) { ShaderBrush(ImageShader(tile, TileMode.Repeated, TileMode.Repeated)) }
    return drawBehind { drawRect(brush = brush) }
}
