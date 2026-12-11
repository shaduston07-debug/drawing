package com.mangashaduston.vaultgallery

import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private data class Entry(val key: String, val uri: Uri, val isVideo: Boolean, val favorite: Boolean, val dateMs: Long)

/** Full-screen swipe viewer for phone or vault items. */
@Composable
fun MediaViewer(model: AppViewModel, system: SystemUi, request: ViewerRequest, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vault = model.vault
    val phone = model.phone

    val entries: List<Entry> = when (request.source) {
        Source.Phone -> phone.items.map { Entry("phone:${it.id}", it.uri, it.isVideo, it.favorite, it.dateMs) }
        Source.Vault -> vault.items.map { Entry(it.id, Uri.fromFile(vault.file(it)), it.isVideo, it.favorite, it.addedAt) }
    }
    val pager = rememberPagerState(initialPage = request.startIndex.coerceIn(0, maxOf(0, entries.size - 1))) { entries.size }
    var chrome by remember { mutableStateOf(true) }
    var vaultMenu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    BackHandler { onClose() }
    LaunchedEffect(entries.isEmpty()) { if (entries.isEmpty()) onClose() }
    if (entries.isEmpty()) return

    val current = entries[pager.currentPage.coerceIn(0, entries.size - 1)]
    val phoneItem = if (request.source == Source.Phone) phone.items.getOrNull(pager.currentPage) else null
    val vaultItem = if (request.source == Source.Vault) vault.items.getOrNull(pager.currentPage) else null

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(state = pager, key = { entries.getOrNull(it)?.key ?: it }, modifier = Modifier.fillMaxSize()) { page ->
            val entry = entries.getOrNull(page) ?: return@HorizontalPager
            if (entry.isVideo) {
                VideoPage(entry.uri, isCurrent = page == pager.currentPage, onTap = { chrome = !chrome })
            } else {
                val image by produceState<ImageBitmap?>(null, entry.uri) {
                    value = decodeImage(context, entry.uri)?.asImageBitmap()
                }
                val bitmap = image
                if (bitmap == null) {
                    CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
                } else {
                    ZoomableImage(bitmap, onTap = { chrome = !chrome })
                }
            }
        }

        AnimatedVisibility(chrome, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
            Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).statusBarsPadding().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                Column {
                    Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(current.dateMs)), color = Color.White)
                    Text("${pager.currentPage + 1} of ${entries.size}", color = Color.White.copy(alpha = 0.7f))
                }
            }
        }

        AnimatedVisibility(chrome, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
            Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).navigationBarsPadding().padding(4.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when (request.source) {
                    Source.Phone -> if (phoneItem != null) {
                        IconButton(onClick = { system.share(listOf(phoneItem.uri), if (phoneItem.isVideo) "video/*" else "image/*") }) {
                            Icon(Icons.Filled.Share, "Share", tint = Color.White)
                        }
                        Box {
                            IconButton(onClick = { vaultMenu = true }) { Icon(Icons.Filled.Lock, "Add to vault", tint = Color.White) }
                            DropdownMenu(expanded = vaultMenu, onDismissRequest = { vaultMenu = false }) {
                                DropdownMenuItem(text = { Text("Copy to vault") }, onClick = {
                                    vaultMenu = false
                                    scope.launch {
                                        val ok = vault.import(listOf(phoneItem.uri)).isNotEmpty()
                                        system.toast(if (ok) "Copied to the vault" else "Couldn't copy to the vault")
                                    }
                                })
                                DropdownMenuItem(text = { Text("Move to vault (removes from phone)") }, onClick = {
                                    vaultMenu = false
                                    scope.launch {
                                        val copied = vault.import(listOf(phoneItem.uri))
                                        if (copied.isEmpty()) system.toast("Couldn't copy to the vault")
                                        else system.launch(phone.deleteRequest(copied))
                                    }
                                })
                            }
                        }
                        IconButton(onClick = { system.launch(phone.favoriteRequest(listOf(phoneItem.uri), !phoneItem.favorite)) }) {
                            Icon(if (phoneItem.favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, "Favorite", tint = Color.White)
                        }
                        IconButton(onClick = { system.launch(phone.deleteRequest(listOf(phoneItem.uri))) }) {
                            Icon(Icons.Filled.Delete, "Delete from phone", tint = Color.White)
                        }
                    }
                    Source.Vault -> if (vaultItem != null) {
                        IconButton(onClick = { system.share(listOf(vault.shareUri(vaultItem)), vault.mimeType(vaultItem)) }) {
                            Icon(Icons.Filled.Share, "Share", tint = Color.White)
                        }
                        IconButton(onClick = { vault.setFavorite(setOf(vaultItem.id), !vaultItem.favorite) }) {
                            Icon(if (vaultItem.favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, "Favorite", tint = Color.White)
                        }
                        TextButton(onClick = {
                            scope.launch {
                                val n = vault.saveToPhone(listOf(vaultItem))
                                system.toast(if (n == 1) "Saved to your phone's gallery" else "Couldn't save")
                            }
                        }) { Text("Save to phone", color = Color.White) }
                        IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete", tint = Color.White) }
                    }
                }
            }
        }
    }

    if (confirmDelete && vaultItem != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete from the vault?") },
            text = { Text("This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vault.delete(setOf(vaultItem.id))
                }) { Text("Delete", color = Color(0xFFE5484D)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

/** Pinch or double-tap to zoom; swiping pages only when not zoomed in. */
@Composable
private fun ZoomableImage(bitmap: ImageBitmap, onTap: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = {
                        if (scale > 1f) {
                            scale = 1f; offset = Offset.Zero
                        } else scale = 2.5f
                    },
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.size > 1 || scale > 1f) {
                            scale = (scale * event.calculateZoom()).coerceIn(1f, 6f)
                            val maxX = size.width * (scale - 1) / 2
                            val maxY = size.height * (scale - 1) / 2
                            val next = offset + event.calculatePan()
                            offset = if (scale == 1f) Offset.Zero
                            else Offset(next.x.coerceIn(-maxX, maxX), next.y.coerceIn(-maxY, maxY))
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        Image(
            bitmap, contentDescription = null, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale; scaleY = scale
                translationX = offset.x; translationY = offset.y
            },
        )
    }
}

@Composable
private fun VideoPage(uri: Uri, isCurrent: Boolean, onTap: () -> Unit) {
    var playing by remember(uri) { mutableStateOf(false) }
    LaunchedEffect(isCurrent) { if (!isCurrent) playing = false }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (playing) {
            AndroidView(
                factory = { ctx ->
                    VideoView(ctx).apply {
                        val controller = MediaController(ctx)
                        controller.setAnchorView(this)
                        setMediaController(controller)
                        setVideoURI(uri)
                        setOnPreparedListener { start() }
                    }
                },
                onRelease = { it.stopPlayback() },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) })
            IconButton(onClick = { playing = true }, modifier = Modifier.size(84.dp).background(Color.White.copy(alpha = 0.2f), androidx.compose.foundation.shape.CircleShape)) {
                Icon(Icons.Filled.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(48.dp))
            }
        }
    }
}
