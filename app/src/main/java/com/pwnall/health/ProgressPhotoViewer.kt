package com.pwnall.health

import android.graphics.ImageDecoder
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** How far a pinch brings a photograph nearer. */
private const val MAX_ZOOM = 5f

/**
 * A progress photograph over the whole screen, inside the app: handed to a gallery to be looked at, it would leave
 * the app for whatever opens pictures, which may keep it. The window takes the app's own guard against screenshots.
 */
@Composable
internal fun ProgressPhotoViewer(file: String, caption: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(File(progressPhotoDir(context), file)))
                    .asImageBitmap()
            }.getOrNull()
        }
    }
    var zoom by remember { mutableFloatStateOf(1f) }
    var shift by remember { mutableStateOf(Offset.Zero) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).semantics { paneTitle = caption }) {
            image?.let { picture ->
                Image(
                    picture,
                    contentDescription = caption,
                    Modifier.fillMaxSize()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, pinch, _ ->
                                zoom = (zoom * pinch).coerceIn(1f, MAX_ZOOM)
                                // Held so that the picture never leaves the screen it fills.
                                val reach = Offset(size.width * (zoom - 1f) / 2f, size.height * (zoom - 1f) / 2f)
                                shift = Offset(
                                    (shift.x + pan.x).coerceIn(-reach.x, reach.x),
                                    (shift.y + pan.y).coerceIn(-reach.y, reach.y),
                                )
                            }
                        }
                        .graphicsLayer {
                            scaleX = zoom
                            scaleY = zoom
                            translationX = shift.x
                            translationY = shift.y
                        },
                    contentScale = ContentScale.Fit,
                )
            }
            IconButton(
                onClick = onClose,
                Modifier.align(Alignment.TopEnd).safeDrawingPadding(),
                colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White),
            ) {
                Icon(Icons.Outlined.Close, stringResource(R.string.common_close))
            }
        }
    }
}
