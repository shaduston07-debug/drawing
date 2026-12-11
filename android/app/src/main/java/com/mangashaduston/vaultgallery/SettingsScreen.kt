package com.mangashaduston.vaultgallery

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(model: AppViewModel, system: SystemUi, changePasscode: () -> Unit) {
    val context = LocalContext.current
    var confirmErase by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = { model.lock() }) { Icon(Icons.Filled.Lock, "Lock now") } },
            )
        },
        contentWindowInsets = WindowInsetsZero,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            Header("Passcode")
            ListItem(
                headlineContent = { Text("Change passcode") },
                supportingContent = { Text("Currently a ${model.codeLength}-digit code") },
                modifier = Modifier.clickable(onClick = changePasscode),
            )
            ListItem(headlineContent = { Text("Lock now") }, modifier = Modifier.clickable { model.lock() })
            Header("Auto-lock")
            for ((seconds, label) in listOf(0 to "Immediately", 60 to "After 1 minute", 300 to "After 5 minutes")) {
                ListItem(
                    headlineContent = { Text(label) },
                    leadingContent = { RadioButton(selected = model.autoLockSeconds == seconds, onClick = null) },
                    modifier = Modifier.selectable(model.autoLockSeconds == seconds) { model.setAutoLock(seconds) },
                )
            }
            Note("After 5 wrong tries the keypad pauses, for longer each time. The app is hidden from recent apps and screenshots.")
            HorizontalDivider()

            Header("Phone photos")
            ListItem(
                headlineContent = { Text("Access") },
                supportingContent = {
                    Text(when (model.phone.access) {
                        PhotoAccess.Full -> "All photos and videos"
                        PhotoAccess.Partial -> "Only selected photos"
                        PhotoAccess.None -> "Off"
                    })
                },
                trailingContent = { TextButton(onClick = { system.openAppSettings() }) { Text("Change") } },
            )
            HorizontalDivider()

            Header("Vault")
            ListItem(headlineContent = { Text("Items") }, trailingContent = { Text("${model.vault.items.size}") })
            ListItem(
                headlineContent = { Text("Storage") },
                trailingContent = { Text(Formatter.formatShortFileSize(context, model.vault.totalBytes)) },
            )
            ListItem(
                headlineContent = { Text("Erase vault", color = Color(0xFFE5484D)) },
                modifier = Modifier.clickable(enabled = model.vault.items.isNotEmpty()) { confirmErase = true },
            )
            Note("Vault items live only in this app's private storage. They're never backed up and are deleted if you uninstall the app.")
        }
    }

    if (confirmErase) {
        AlertDialog(
            onDismissRequest = { confirmErase = false },
            title = { Text("Erase every item in the vault?") },
            text = { Text("Photos on your phone aren't affected. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = { confirmErase = false; model.vault.eraseAll() }) {
                    Text("Erase", color = Color(0xFFE5484D))
                }
            },
            dismissButton = { TextButton(onClick = { confirmErase = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Header(text: String) {
    Text(text, color = MaterialTheme.colorScheme.primary, fontSize = 14.sp,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 20.dp, bottom = 4.dp))
}

@Composable
private fun Note(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
}
