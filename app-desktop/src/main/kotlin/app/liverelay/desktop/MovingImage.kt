package app.liverelay.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jetbrains.skia.AnimationDisposalMode
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.Image as SkImage

/** A still picture or an animated one. Pictures are drawn one after the other, so that a long GIF needs no more memory than a short one. */
@Composable fun MovingImage(name: String, load: () -> ByteArray?, modifier: Modifier) { var now by remember(name) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(name) { withContext(Dispatchers.Default) { val codec = runCatching { load()?.let { Codec.makeFromData(Data.makeFromBytes(it)) } }.getOrNull() ?: return@withContext
        codec.use { c -> Bitmap().use { b -> b.allocPixels(c.imageInfo); val n = c.frameCount.coerceAtLeast(1); val info = if (n > 1) c.framesInfo else emptyArray(); var i = 0; var next = System.nanoTime()
            while (true) {
                // Most pictures of a GIF only change the one before, which is still in the bitmap.
                val need = info.getOrNull(i)?.requiredFrame ?: -1
                if (n == 1) c.readPixels(b) else if (need >= 0 && i > 0 && need <= i - 1 && info[i - 1].disposalMethod != AnimationDisposalMode.RESTORE_PREVIOUS) c.readPixels(b, i, i - 1) else c.readPixels(b, i)
                now = SkImage.makeFromBitmap(b).use { it.toComposeImageBitmap() }; if (n == 1) break
                next = maxOf(next + info[i].duration.coerceAtLeast(20) * 1_000_000L, System.nanoTime()); i = (i + 1) % n; delay((next - System.nanoTime()) / 1_000_000)
            } } } } }
    Box(modifier, contentAlignment = Alignment.Center) { now?.let { Image(it, null, contentScale = ContentScale.Fit, filterQuality = FilterQuality.Medium, modifier = Modifier.matchParentSize()) } }
}
