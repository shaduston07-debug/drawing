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
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        model.keepUnlockedForSystemUi = true
        activityLauncher(Intent.createChooser(send, null))
    }

    fun openAppSettings() {
        model.keepUnlockedForSystemUi = true
        activityLauncher(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        )
    }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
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
    val file = zipper.ready ?: return
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val size = android.text.format.Formatter.formatShortFileSize(LocalContext.current, file.length())
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { zipper.discard() },
        title = { Text("Zip ready") },
        text = {
            Text(buildString {
                append("${file.name} ($size)")
                if (zipper.skipped > 0) append("\n\n${zipper.skipped} items couldn't be read and were left out.")
                append("\n\nSaving it to Downloads puts a copy outside the vault, where other apps can see it.")
            })
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                scope.launch {
                    val ok = zipper.saveToDownloads(file)
                    system.toast(if (ok) "Saved to Downloads" else "Couldn't save the zip")
                    zipper.discard()
                }
            }) { Text("Save to Downloads") }
        },
        dismissButton = {
            androidx.compose.foundation.layout.Row {
                androidx.compose.material3.TextButton(onClick = { zipper.discard() }) { Text("Cancel") }
                androidx.compose.material3.TextButton(onClick = {
                    system.share(listOf(zipper.shareUri(file)), "application/zip")
                    // Keep the file: the app you share to reads it after this dialog closes.
                    zipper.ready = null
                }) { Text("Share") }
            }
        },
    )
}
