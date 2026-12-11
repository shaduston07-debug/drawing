package com.mangashaduston.vaultgallery

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Gradient = Brush.verticalGradient(listOf(Color(0xFF29206E), Color(0xFF6131A8)))

/** Dots plus a number pad. [onComplete] returns false to shake and clear. */
@Composable
fun PasscodeEntry(
    title: String,
    message: String?,
    length: Int,
    disabled: Boolean = false,
    onComplete: suspend (String) -> Boolean,
    footer: @Composable () -> Unit = {},
) {
    var entered by remember(length) { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    val shake = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    fun press(digit: Char) {
        if (checking || disabled || entered.length >= length) return
        entered += digit
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (entered.length == length) {
            val code = entered
            checking = true
            scope.launch {
                val ok = onComplete(code)
                if (!ok) {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    for (x in listOf(18f, -18f, 12f, -12f, 6f, 0f)) shake.animateTo(x, tween(45))
                    delay(100)
                }
                entered = ""
                checking = false
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Gradient).safeDrawingPadding(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Filled.Lock, contentDescription = null, tint = Color.White, modifier = Modifier.size(40.dp))
            Spacer(Modifier.height(16.dp))
            Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(
                message ?: "",
                color = Color.White.copy(alpha = 0.8f), fontSize = 15.sp, textAlign = TextAlign.Center,
                modifier = Modifier.heightIn(min = 44.dp),
            )
            Row(
                Modifier.offset(x = shake.value.dp).semantics { contentDescription = "${entered.length} of $length digits entered" },
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                repeat(length) { i ->
                    Box(
                        Modifier.size(14.dp).clip(CircleShape)
                            .border(1.5.dp, Color.White, CircleShape)
                            .background(if (i < entered.length) Color.White else Color.Transparent)
                    )
                }
            }
            Spacer(Modifier.height(40.dp))
            val rows = listOf("123", "456", "789", " 0<")
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                for (row in rows) {
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        for (key in row) {
                            Key(key, enabled = !disabled) {
                                if (key == '<') {
                                    if (entered.isNotEmpty() && !checking) entered = entered.dropLast(1)
                                } else press(key)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) { footer() }
        }
    }
}

@Composable
private fun Key(key: Char, enabled: Boolean, onClick: () -> Unit) {
    val alpha = if (enabled) 1f else 0.35f
    when (key) {
        ' ' -> Spacer(Modifier.size(76.dp))
        '<' -> Box(
            Modifier.size(76.dp).clip(CircleShape).clickable(onClick = onClick)
                .semantics { contentDescription = "Delete" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = Color.White.copy(alpha = alpha))
        }
        else -> Box(
            Modifier.size(76.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f * alpha))
                .clickable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Text(key.toString(), color = Color.White.copy(alpha = alpha), fontSize = 32.sp)
        }
    }
}

private enum class SetupStep { Current, New, Confirm }

/** Creates the passcode on first launch, or changes it from Settings. */
@Composable
fun PasscodeSetupScreen(model: AppViewModel, changing: Boolean, onDone: () -> Unit) {
    var step by remember { mutableStateOf(if (changing) SetupStep.Current else SetupStep.New) }
    var length by remember { mutableStateOf(6) }
    var first by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    val title = when (step) {
        SetupStep.Current -> "Enter Your Current Passcode"
        SetupStep.New -> if (changing) "Enter a New Passcode" else "Create a Passcode"
        SetupStep.Confirm -> "Confirm Your Passcode"
    }
    val defaultMessage = when (step) {
        SetupStep.New -> if (changing) null else "This code is the only way to open your gallery."
        SetupStep.Confirm -> "Enter the same code again."
        SetupStep.Current -> null
    }

    PasscodeEntry(
        title = title,
        message = message ?: defaultMessage,
        length = if (step == SetupStep.Current) model.codeLength else length,
        onComplete = { code ->
            when (step) {
                SetupStep.Current -> if (model.verify(code)) {
                    message = null; step = SetupStep.New; true
                } else {
                    message = "Incorrect passcode."; false
                }
                SetupStep.New -> {
                    first = code; message = null; step = SetupStep.Confirm; true
                }
                SetupStep.Confirm -> if (code == first) {
                    model.setPasscode(code); onDone(); true
                } else {
                    message = "Passcodes didn't match. Try again."; step = SetupStep.New; false
                }
            }
        },
        footer = {
            when {
                step == SetupStep.New -> TextButton(onClick = { length = if (length == 6) 4 else 6 }) {
                    Text(if (length == 6) "Use a 4-digit code" else "Use a 6-digit code", color = Color.White)
                }
                changing -> TextButton(onClick = onDone) { Text("Cancel", color = Color.White) }
            }
        },
    )
}

@Composable
fun LockScreen(model: AppViewModel) {
    var message by remember { mutableStateOf<String?>(null) }
    var showForgot by remember { mutableStateOf(false) }
    var confirmErase by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val remaining = model.lockoutRemainingMillis(now)

    PasscodeEntry(
        title = "Enter Passcode",
        message = if (remaining > 0) "Too many wrong attempts.\nTry again in ${formatWait(remaining)}." else message,
        length = model.codeLength,
        disabled = remaining > 0,
        onComplete = { code ->
            val ok = model.unlock(code)
            if (!ok) {
                now = System.currentTimeMillis()
                val n = model.failedAttempts
                message = if (n == 1) "Wrong passcode." else "Wrong passcode ($n attempts)."
            }
            ok
        },
        footer = {
            TextButton(onClick = { showForgot = true }) { Text("Forgot passcode?", color = Color.White) }
        },
    )

    if (showForgot) {
        AlertDialog(
            onDismissRequest = { showForgot = false },
            title = { Text("Forgot your passcode?") },
            text = { Text("Your passcode can't be recovered or bypassed. The only way back in is to erase everything in the vault and start over. Photos on your phone aren't affected.") },
            confirmButton = { TextButton(onClick = { showForgot = false; confirmErase = true }) { Text("Erase vault…") } },
            dismissButton = { TextButton(onClick = { showForgot = false }) { Text("Cancel") } },
        )
    }
    if (confirmErase) {
        AlertDialog(
            onDismissRequest = { confirmErase = false },
            title = { Text("Erase everything?") },
            text = { Text("Every photo and video in the vault will be permanently deleted. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = { confirmErase = false; model.resetEverything() }) {
                    Text("Erase", color = Color(0xFFE5484D))
                }
            },
            dismissButton = { TextButton(onClick = { confirmErase = false }) { Text("Cancel") } },
        )
    }
}

private fun formatWait(ms: Long): String {
    val s = ((ms + 999) / 1000).toInt()
    return if (s >= 60) "%d:%02d".format(s / 60, s % 60) else "$s seconds"
}
