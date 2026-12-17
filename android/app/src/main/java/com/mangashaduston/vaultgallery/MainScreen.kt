package com.mangashaduston.vaultgallery

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import kotlinx.coroutines.launch

enum class Source { Phone, Vault }

data class ViewerRequest(val source: Source, val startIndex: Int)

/** Opens Android's own screens (delete prompts, file picker, share sheet) without locking the app. */
class SystemUi(
    private val model: AppViewModel,
    private val context: android.content.Context,
    private val senderLauncher: (IntentSenderRequest) -> Unit,
    private val activityLauncher: (Intent) -> Unit,
) {
    fun launch(pendingIntent: PendingIntent) {
        model.keepUnlockedForSystemUi = true
        senderLauncher(IntentSenderRequest.Builder(pendingIntent.intentSender).build())
    }

    fun share(uris: List<Uri>, mime: String) {
        if (uris.isEmpty()) return
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        send.type = mime
        // Attach the files as ClipData too: some apps (Gmail among them) only get read access this way.
        val clip = android.content.ClipData.newRawUri(null, uris[0])
        uris.drop(1).forEach { clip.addItem(android.content.ClipData.Item(it)) }
        send.clipData = clip
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        model.keepUnlockedForSystemUi = true
        activityLauncher(Intent.createChooser(send, null))
    }

    fun shareText(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            .putExtra(Intent.EXTRA_SUBJECT, "Vault Gallery crash report")
        model.keepUnlockedForSystemUi = true
        activityLauncher(Intent.createChooser(send, null))
    }

    fun openDownloads() {
        model.keepUnlockedForSystemUi = true
        activityLauncher(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS))
    }

    fun openAppSettings() {
        model.keepUnlockedForSystemUi = true
        activityLauncher(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        )
    }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
}

@Composable
fun MainScreen(model: AppViewModel) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableStateOf(0) }
    var viewer by remember { mutableStateOf<ViewerRequest?>(null) }
    var changingPasscode by remember { mutableStateOf(false) }

    val senderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        model.keepUnlockedForSystemUi = false
    }
    val activityLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.keepUnlockedForSystemUi = false
        model.phone.refresh()
    }
    val system = remember(model) {
        SystemUi(model, context, { senderLauncher.launch(it) }, { activityLauncher.launch(it) })
    }

    // A zip opened from another app is imported as soon as the vault is unlocked.
    LaunchedEffect(model.pendingZips) {
        val uris = model.pendingZips
        if (uris.isNotEmpty()) {
            model.pendingZips = emptyList()
            viewer = null
            tab = 1
            model.importZips(uris)
        }
    }
    LaunchedEffect(model.zipImportResult) {
        val r = model.zipImportResult ?: return@LaunchedEffect
        model.zipImportResult = null
        system.toast(buildString {
            append(when (r.added) { 0 -> "No photos or videos were added"; 1 -> "Added 1 item from the zip"; else -> "Added ${r.added} items from the zip" })
            if (r.skipped > 0) append(". ${r.skipped} other files were left out")
            if (r.failedZips > 0) append(". ${r.failedZips} zip${if (r.failedZips == 1) "" else "s"} couldn't be opened")
            if (r.outOfSpace) append(". Stopped: your phone is almost out of space")
        })
    }

    if (changingPasscode) {
        BackHandler { changingPasscode = false }
        PasscodeSetupScreen(model, changing = true, onDone = {
            changingPasscode = false
            system.toast("Passcode changed")
        })
        return
    }

    viewer?.let { request ->
        MediaViewer(model, system, request, onClose = { viewer = null })
        return
    }

    ZipReadyDialog(model, system)
    CrashReportDialog(system)

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0, onClick = { tab = 0 },
                    icon = { Icon(painterResource(R.drawable.ic_photos), contentDescription = null) },
                    label = { Text("Phone") },
                )
                NavigationBarItem(
                    selected = tab == 1, onClick = { tab = 1 },
                    icon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                    label = { Text("Vault") },
                )
                NavigationBarItem(
                    selected = tab == 2, onClick = { tab = 2 },
                    icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                    label = { Text("Settings") },
                )
            }
        },
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (tab) {
                0 -> PhoneScreen(model, system, open = { viewer = ViewerRequest(Source.Phone, it) })
                1 -> VaultScreen(model, system, open = { viewer = ViewerRequest(Source.Vault, it) })
                else -> SettingsScreen(model, system, changePasscode = { changingPasscode = true })
            }
        }
    }
}

@Composable
private fun ZipReadyDialog(model: AppViewModel, system: SystemUi) {
    val zipper = model.zipper
    zipper.failure?.let { failure ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { zipper.dismiss() },
            title = { Text("Couldn't make the zip") },
            text = {
                Text(when (failure) {
                    ZipFailure.OutOfSpace -> "Your phone is running out of storage, so the zip was stopped and removed. Free up space, or zip fewer items at a time."
                    ZipFailure.NothingReadable -> "None of the selected items could be read."
                    ZipFailure.CantWrite -> "The zip couldn't be saved to Downloads. Check that your phone has free space, then try again."
                })
            },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { zipper.dismiss() }) { Text("OK") } },
        )
        return
    }
    val zip = zipper.ready ?: return
    val context = LocalContext.current
    val size = android.text.format.Formatter.formatShortFileSize(context, zip.bytes)
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { zipper.dismiss() },
        title = { Text("Saved to Downloads") },
        text = {
            Text(buildString {
                append("${zip.name} ($size) is in your phone's Downloads folder. You can share or email it from there any time.")
                if (zip.shrunkVideos > 0) append("\n\n${zip.shrunkVideos} videos were made smaller (720p).")
                if (zip.leftOutVideos > 0) append("\n\n${zip.leftOutVideos} videos were left out, as you chose.")
                if (zip.shrunkPhotos > 0) {
                    val saved = android.text.format.Formatter.formatShortFileSize(context, zip.savedBytes)
                    append("\n\n${zip.shrunkPhotos} photos were made smaller. Saved $saved in all.")
                }
                if (zip.skipped > 0) append("\n\n${zip.skipped} items couldn't be read and were left out.")
                if (zip.bytes > 25L * 1024 * 1024) {
                    append("\n\nIt's bigger than 25 MB, the limit for most email. Share it to Google Drive or another cloud app instead.")
                }
                append("\n\nThe Downloads folder is outside the vault, so other apps can see this zip.")
            })
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                system.share(listOf(zip.uri), "application/zip")
                zipper.dismiss()
            }) { Text("Share") }
        },
        dismissButton = {
            androidx.compose.foundation.layout.Row {
                androidx.compose.material3.TextButton(onClick = {
                    system.openDownloads()
                    zipper.dismiss()
                }) { Text("Open Downloads") }
                androidx.compose.material3.TextButton(onClick = { zipper.dismiss() }) { Text("Done") }
            }
        },
    )
}

/** Shown once after a crash, so the report can be sent to whoever is fixing the app. */
@Composable
private fun CrashReportDialog(system: SystemUi) {
    val context = LocalContext.current
    var report by remember { mutableStateOf(CrashLog.read(context)) }
    val text = report ?: return
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { CrashLog.clear(context); report = null },
        title = { Text("Vault Gallery stopped last time") },
        text = { Text("A crash report was saved. It contains only technical details: no photos, file names or passcode. Sharing it helps get the problem fixed.") },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                system.shareText(text)
                CrashLog.clear(context)
                report = null
            }) { Text("Share report") }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = { CrashLog.clear(context); report = null }) { Text("Dismiss") }
        },
    )
}
