package com.mangashaduston.vaultgallery

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

@Composable
fun Thumb(
    key: String,
    load: suspend () -> Bitmap?,
    durationMs: Long?,
    favorite: Boolean,
    selected: Boolean?,
    onClick: () -> Unit,
) {
    val image by produceState<ImageBitmap?>(ImageCache.get(key)?.asImageBitmap(), key) {
        if (value == null) value = load()?.also { ImageCache.put(key, it) }?.asImageBitmap()
    }
    Box(
        Modifier.aspectRatio(1f)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
    ) {
        image?.let { Image(it, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (favorite) {
            Icon(Icons.Filled.Favorite, null, tint = Color.White,
                modifier = Modifier.align(Alignment.BottomStart).padding(5.dp).size(14.dp))
        }
        if (durationMs != null) {
            Text(formatDuration(durationMs), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp))
        }
        if (selected != null) {
            if (selected) {
                Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.25f)))
                Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.TopEnd).padding(5.dp).size(22.dp).background(Color.White, CircleShape))
            } else {
                Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp).clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.25f)))
            }
        }
    }
}

fun formatDuration(ms: Long): String {
    val s = (ms / 1000).toInt()
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
private fun FilterRow(current: MediaFilter, onChange: (MediaFilter) -> Unit) {
    Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (f in MediaFilter.entries) {
            FilterChip(selected = f == current, onClick = { onChange(f) }, label = { Text(f.label) })
        }
    }
}

@Composable
private fun ImportBar(progress: ImportProgress?) {
    if (progress == null) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        if (progress.total < 0) {
            // Unzipping: the number of photos isn't known until the end.
            Text("Unzipping into the vault… ${progress.done} added", fontSize = 13.sp)
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else {
            Text("Adding ${minOf(progress.done + 1, progress.total)} of ${progress.total} to the vault…", fontSize = 13.sp)
            LinearProgressIndicator(progress = { progress.done.toFloat() / progress.total }, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ZipBar(progress: ImportProgress?) {
    if (progress == null) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text("Zipping ${minOf(progress.done + 1, progress.total)} of ${progress.total}…", fontSize = 13.sp)
        LinearProgressIndicator(progress = { progress.done.toFloat() / progress.total }, modifier = Modifier.fillMaxWidth())
    }
}

/** Asks how small to make the zip, then packs the selected items. The result shows in ZipReadyDialog. */
@Composable
private fun ZipButton(model: AppViewModel, enabled: Boolean, sources: () -> List<ZipSource>) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = context.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE)
    var choosing by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(ZipOptions.load(context)) }

    fun go() {
        options.save(context)
        model.startZip(sources, options)
    }

    // Ask once (Android 13+) to show zip progress as a notification; zipping works either way.
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        model.keepUnlockedForSystemUi = false
        go()
    }
    IconButton(onClick = { choosing = true }, enabled = enabled && !model.zipper.busy) {
        Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_zip), "Make a zip")
    }
    if (!choosing) return

    val list = remember { sources() }
    val photoBytes = list.filter { !it.isVideo }.sumOf { it.sizeBytes }
    val videoBytes = list.filter { it.isVideo }.sumOf { it.sizeBytes }
    val photoCount = list.count { !it.isVideo }
    val videoCount = list.size - photoCount
    fun mb(bytes: Long) = android.text.format.Formatter.formatShortFileSize(context, bytes)

    AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text("Make a zip") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("$photoCount photos (${mb(photoBytes)}) and $videoCount videos (${mb(videoBytes)}) selected.", fontSize = 14.sp)
                Spacer(Modifier.height(12.dp))
                Text("Photo size", fontWeight = FontWeight.SemiBold)
                for (size in PhotoSize.entries) {
                    ChoiceRow(size.label, size.detail, options.photos == size) { options = options.copy(photos = size) }
                }
                if (videoCount > 0) {
                    Spacer(Modifier.height(12.dp))
                    Text("Videos", fontWeight = FontWeight.SemiBold)
                    for (choice in VideoChoice.entries) {
                        ChoiceRow(choice.label, choice.detail, options.videos == choice) { options = options.copy(videos = choice) }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("About ${mb(estimate(photoBytes, photoCount, videoBytes, options))} when done.", fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                choosing = false
                val needsAsking = android.os.Build.VERSION.SDK_INT >= 33 &&
                    androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) !=
                    android.content.pm.PackageManager.PERMISSION_GRANTED &&
                    !prefs.getBoolean("askedNotifications", false)
                if (needsAsking) {
                    prefs.edit().putBoolean("askedNotifications", true).apply()
                    model.keepUnlockedForSystemUi = true
                    askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    go()
                }
            }) { Text("Make zip") }
        },
        dismissButton = { TextButton(onClick = { choosing = false }) { Text("Cancel") } },
    )
}

@Composable
private fun ChoiceRow(label: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 8.dp)) {
            Text(label)
            Text(detail, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A rough guess at the zip's size, so you can choose before waiting. */
private fun estimate(photoBytes: Long, photoCount: Int, videoBytes: Long, options: ZipOptions): Long {
    val perPhoto = when (options.photos) {
        PhotoSize.High -> 1_300_000L
        PhotoSize.Medium -> 550_000L
        PhotoSize.Small -> 220_000L
    }
    val photos = minOf(photoBytes, perPhoto * photoCount)
    val videos = when (options.videos) {
        VideoChoice.Keep -> videoBytes
        VideoChoice.Smaller -> videoBytes / 4
        VideoChoice.LeaveOut -> 0L
    }
    return photos + videos
}

@Composable
private fun SelectionBar(count: Int, content: @Composable () -> Unit) {
    Surface(tonalElevation = 3.dp) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (count == 0) "Select items" else "$count selected", Modifier.weight(1f).padding(start = 8.dp))
            content()
        }
    }
}

@Composable
private fun Empty(title: String, text: String, action: @Composable () -> Unit = {}) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(20.dp))
        action()
    }
}

/** Every photo and video on the phone, live from the system gallery. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneScreen(model: AppViewModel, system: SystemUi, open: (Int) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val phone = model.phone
    val scope = rememberCoroutineScope()
    var selecting by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf(setOf<Long>()) }
    var vaultMenu by remember { mutableStateOf(false) }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        model.keepUnlockedForSystemUi = false
        phone.refresh()
    }
    fun askPermission() {
        model.keepUnlockedForSystemUi = true
        permissions.launch(phone.permissions)
    }
    fun endSelection() {
        selecting = false
        selection = emptySet()
    }
    BackHandler(enabled = selecting) { endSelection() }

    fun toVault(items: List<PhoneItem>, move: Boolean) {
        scope.launch {
            val copied = model.vault.import(items.map { it.uri })
            endSelection()
            when {
                copied.isEmpty() -> system.toast("Couldn't copy to the vault")
                move -> system.launch(phone.deleteRequest(copied))
                else -> system.toast("Copied ${copied.size} to the vault")
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Phone") },
                navigationIcon = { IconButton(onClick = { model.lock() }) { Icon(Icons.Filled.Lock, "Lock now") } },
                actions = {
                    if (phone.access != PhotoAccess.None && phone.items.isNotEmpty()) {
                        if (selecting) {
                            val allSelected = phone.items.all { it.id in selection }
                            TextButton(onClick = {
                                selection = if (allSelected) emptySet() else phone.items.mapTo(HashSet()) { it.id }
                            }) { Text(if (allSelected) "Deselect all" else "Select all") }
                        }
                        TextButton(onClick = { if (selecting) endSelection() else selecting = true }) {
                            Text(if (selecting) "Done" else "Select")
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (selecting) {
                val picked = phone.items.filter { it.id in selection }
                SelectionBar(picked.size) {
                    Box {
                        IconButton(onClick = { vaultMenu = true }, enabled = picked.isNotEmpty()) { Icon(Icons.Filled.Lock, "Add to vault") }
                        DropdownMenu(expanded = vaultMenu, onDismissRequest = { vaultMenu = false }) {
                            DropdownMenuItem(text = { Text("Copy to vault") }, onClick = { vaultMenu = false; toVault(picked, move = false) })
                            DropdownMenuItem(text = { Text("Move to vault (removes from phone)") }, onClick = { vaultMenu = false; toVault(picked, move = true) })
                        }
                    }
                    IconButton(onClick = { system.share(picked.map { it.uri }, if (picked.all { it.isVideo }) "video/*" else if (picked.none { it.isVideo }) "image/*" else "*/*") },
                        enabled = picked.isNotEmpty()) { Icon(Icons.Filled.Share, "Share") }
                    IconButton(onClick = { system.launch(phone.favoriteRequest(picked.map { it.uri }, !picked.all { it.favorite })) },
                        enabled = picked.isNotEmpty()) { Icon(Icons.Filled.FavoriteBorder, "Favorite") }
                    ZipButton(model, picked.isNotEmpty()) { Zipper.phoneSources(context, picked) }
                    IconButton(onClick = { system.launch(phone.deleteRequest(picked.map { it.uri })); endSelection() },
                        enabled = picked.isNotEmpty()) { Icon(Icons.Filled.Delete, "Delete from phone") }
                }
            }
        },
        contentWindowInsets = WindowInsetsZero,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            when (phone.access) {
                PhotoAccess.None -> Empty(
                    "See your phone's photos",
                    "Allow access to browse every photo and video on this phone from inside Vault Gallery, behind your passcode.",
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Button(onClick = { askPermission() }) { Text("Allow access") }
                        TextButton(onClick = { system.openAppSettings() }) { Text("Open app settings") }
                    }
                }
                else -> {
                    if (phone.access == PhotoAccess.Partial) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("You've allowed only some photos.", fontSize = 13.sp, modifier = Modifier.weight(1f))
                            TextButton(onClick = { askPermission() }) { Text("Change") }
                        }
                    }
                    FilterRow(phone.filter) { phone.changeFilter(it) }
                    ImportBar(model.vault.importProgress)
                    ZipBar(model.zipper.progress)
                    if (phone.loaded && phone.items.isEmpty()) {
                        Empty("Nothing here", "No photos or videos match.")
                    } else {
                        val gridState = rememberLazyGridState()
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(100.dp),
                            state = gridState,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            contentPadding = PaddingValues(top = 6.dp),
                            modifier = Modifier.fillMaxSize().dragToSelect(
                                state = gridState,
                                keys = phone.items.map { it.id },
                                selection = selection,
                                onSelectionChange = { selection = it },
                                onStart = { selecting = true },
                            ),
                        ) {
                            items(phone.items.size, key = { phone.items[it].id }) { index ->
                                val item = phone.items[index]
                                Thumb(
                                    key = "phone:${item.id}",
                                    load = { phone.thumbnail(item) },
                                    durationMs = if (item.isVideo) item.durationMs else null,
                                    favorite = item.favorite,
                                    selected = if (selecting) item.id in selection else null,
                                    onClick = {
                                        if (selecting) selection = selection.toggle(item.id) else open(index)
                                    },
                                )
                            }
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Text("${phone.items.size} items", textAlign = TextAlign.Center, fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.fillMaxWidth().padding(16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Photos and videos kept privately inside the app. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultScreen(model: AppViewModel, system: SystemUi, open: (Int) -> Unit) {
    val vault = model.vault
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf(MediaFilter.All) }
    var selecting by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf(setOf<String>()) }
    var addMenu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val visible = vault.items.filter { filter.matches(it) }

    fun endSelection() {
        selecting = false
        selection = emptySet()
    }
    BackHandler(enabled = selecting) { endSelection() }

    fun importUris(uris: List<android.net.Uri>) {
        model.keepUnlockedForSystemUi = false
        if (uris.isEmpty()) return
        scope.launch {
            val copied = vault.import(uris)
            if (copied.size < uris.size) system.toast("${uris.size - copied.size} items couldn't be added")
        }
    }
    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { importUris(it) }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { importUris(it) }
    val pickZips = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        model.keepUnlockedForSystemUi = false
        model.importZips(uris)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Vault") },
                navigationIcon = { IconButton(onClick = { model.lock() }) { Icon(Icons.Filled.Lock, "Lock now") } },
                actions = {
                    if (vault.items.isNotEmpty()) {
                        if (selecting && visible.isNotEmpty()) {
                            val allSelected = visible.all { it.id in selection }
                            TextButton(onClick = {
                                selection = if (allSelected) emptySet() else visible.mapTo(HashSet()) { it.id }
                            }) { Text(if (allSelected) "Deselect all" else "Select all") }
                        }
                        TextButton(onClick = { if (selecting) endSelection() else selecting = true }) {
                            Text(if (selecting) "Done" else "Select")
                        }
                    }
                    Box {
                        IconButton(onClick = { addMenu = true }) { Icon(Icons.Filled.Add, "Add") }
                        DropdownMenu(expanded = addMenu, onDismissRequest = { addMenu = false }) {
                            DropdownMenuItem(text = { Text("From photo picker") }, onClick = {
                                addMenu = false
                                model.keepUnlockedForSystemUi = true
                                pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                            })
                            DropdownMenuItem(text = { Text("From files") }, onClick = {
                                addMenu = false
                                model.keepUnlockedForSystemUi = true
                                pickFiles.launch(arrayOf("image/*", "video/*"))
                            })
                            DropdownMenuItem(text = { Text("From zip file") }, onClick = {
                                addMenu = false
                                model.keepUnlockedForSystemUi = true
                                pickZips.launch(ZIP_MIME_TYPES)
                            })
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (selecting) {
                val picked = vault.items.filter { it.id in selection }
                SelectionBar(picked.size) {
                    IconButton(onClick = {
                        system.share(picked.map { vault.shareUri(it) }, if (picked.size == 1) vault.mimeType(picked[0]) else "*/*")
                    }, enabled = picked.isNotEmpty()) { Icon(Icons.Filled.Share, "Share") }
                    IconButton(onClick = {
                        vault.setFavorite(selection, !picked.all { it.favorite })
                    }, enabled = picked.isNotEmpty()) { Icon(Icons.Filled.FavoriteBorder, "Favorite") }
                    TextButton(onClick = {
                        scope.launch {
                            val n = vault.saveToPhone(picked)
                            system.toast("Saved $n to your phone's gallery")
                            endSelection()
                        }
                    }, enabled = picked.isNotEmpty()) { Text("Save to phone") }
                    ZipButton(model, picked.isNotEmpty()) { Zipper.vaultSources(vault, picked) }
                    IconButton(onClick = { confirmDelete = true }, enabled = picked.isNotEmpty()) {
                        Icon(Icons.Filled.Delete, "Delete")
                    }
                }
            }
        },
        contentWindowInsets = WindowInsetsZero,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            ImportBar(vault.importProgress)
            ZipBar(model.zipper.progress)
            if (vault.items.isEmpty()) {
                Empty(
                    "Your vault is empty",
                    "Photos and videos in the vault are kept only inside this app, behind your passcode. Hidden from your gallery, file manager and backups. Use the Phone tab to move photos in, or tap +.",
                ) {
                    OutlinedButton(onClick = {
                        model.keepUnlockedForSystemUi = true
                        pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                    }) { Text("Add photos") }
                }
            } else {
                FilterRow(filter) { filter = it }
                val gridState = rememberLazyGridState()
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(100.dp),
                    state = gridState,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    contentPadding = PaddingValues(top = 6.dp),
                    modifier = Modifier.fillMaxSize().dragToSelect(
                        state = gridState,
                        keys = visible.map { it.id },
                        selection = selection,
                        onSelectionChange = { selection = it },
                        onStart = { selecting = true },
                    ),
                ) {
                    items(visible, key = { it.id }) { item ->
                        Thumb(
                            key = "vault:${item.id}",
                            load = { vault.thumbnail(item) },
                            durationMs = item.durationMs,
                            favorite = item.favorite,
                            selected = if (selecting) item.id in selection else null,
                            onClick = {
                                if (selecting) selection = selection.toggle(item.id)
                                else open(vault.items.indexOf(item).coerceAtLeast(0))
                            },
                        )
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("${visible.size} items", textAlign = TextAlign.Center, fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(16.dp))
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${selection.size} items from the vault?") },
            text = { Text("They'll be permanently removed. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    vault.delete(selection)
                    confirmDelete = false
                    endSelection()
                }) { Text("Delete", color = Color(0xFFE5484D)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

fun MediaFilter.matches(item: VaultItem): Boolean = when (this) {
    MediaFilter.All -> true
    MediaFilter.Favorites -> item.favorite
    MediaFilter.Videos -> item.isVideo
}

fun <T> Set<T>.toggle(value: T): Set<T> = if (value in this) this - value else this + value

/** Zip files are labelled in several ways depending on where they came from. */
val ZIP_MIME_TYPES = arrayOf("application/zip", "application/x-zip-compressed", "application/x-zip", "application/octet-stream")

val WindowInsetsZero = androidx.compose.foundation.layout.WindowInsets(0)
