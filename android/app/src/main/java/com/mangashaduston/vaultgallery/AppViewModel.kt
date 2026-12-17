package com.mangashaduston.vaultgallery

import android.app.Application
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.pow

enum class Phase { Setup, Locked, Unlocked }

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val passcode = PasscodeStore(app)
    val vault = VaultStore(app)
    val phone = PhoneLibrary(app)
    val zipper = Zipper(app)

    var phase by mutableStateOf(if (passcode.hasPasscode) Phase.Locked else Phase.Setup)
        private set
    var codeLength by mutableIntStateOf(passcode.length)
        private set
    var failedAttempts by mutableIntStateOf(passcode.failedAttempts)
        private set
    var lockedUntil by mutableLongStateOf(passcode.lockedUntil)
        private set
    var autoLockSeconds by mutableIntStateOf(passcode.autoLockSeconds)
        private set

    /** Set while the app opens a system screen of its own (file picker, share sheet, delete prompt). */
    var keepUnlockedForSystemUi = false

    private var backgroundedAt: Long? = null

    /** Zips opened from another app, waiting until the vault is unlocked. */
    var pendingZips by mutableStateOf<List<android.net.Uri>>(emptyList())
    /** The last zip import's outcome, shown once by the main screen. */
    var zipImportResult by mutableStateOf<ZipImportResult?>(null)

    /** Builds the list off the main thread (it can be thousands of items), then zips it. */
    fun startZip(sources: () -> List<ZipSource>, options: ZipOptions) {
        if (zipper.busy) return
        viewModelScope.launch {
            val list = withContext(Dispatchers.Default) { sources() }
            zipper.make(list, options)
        }
    }

    fun importZips(uris: List<android.net.Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch { zipImportResult = vault.importZips(uris) }
    }

    fun lockoutRemainingMillis(now: Long = System.currentTimeMillis()): Long =
        (lockedUntil - now).coerceAtLeast(0)

    suspend fun unlock(code: String): Boolean {
        if (lockoutRemainingMillis() > 0) return false
        val ok = withContext(Dispatchers.Default) { passcode.verify(code) }
        if (ok) {
            failedAttempts = 0
            lockedUntil = 0
            phase = Phase.Unlocked
        } else {
            failedAttempts += 1
            if (failedAttempts >= FREE_ATTEMPTS) {
                val seconds = min(30.0 * 2.0.pow(failedAttempts - FREE_ATTEMPTS), 3600.0)
                lockedUntil = System.currentTimeMillis() + (seconds * 1000).toLong()
            }
        }
        passcode.failedAttempts = failedAttempts
        passcode.lockedUntil = lockedUntil
        return ok
    }

    suspend fun verify(code: String): Boolean = withContext(Dispatchers.Default) { passcode.verify(code) }

    suspend fun setPasscode(code: String) {
        withContext(Dispatchers.Default) { passcode.set(code) }
        codeLength = code.length
        failedAttempts = 0
        lockedUntil = 0
        phase = Phase.Unlocked
    }

    fun setAutoLock(seconds: Int) {
        autoLockSeconds = seconds
        passcode.autoLockSeconds = seconds
    }

    fun lock() {
        if (phase == Phase.Unlocked) {
            phase = Phase.Locked
            zipper.dismiss()
        }
    }

    fun onBackground() {
        backgroundedAt = SystemClock.elapsedRealtime()
        if (autoLockSeconds == 0 && !keepUnlockedForSystemUi) lock()
    }

    fun onForeground() {
        val since = backgroundedAt
        // Coming back from a screen this app opened (file picker, share sheet) is allowed a
        // little longer, but leaving from there and staying away still locks.
        val allowed = if (keepUnlockedForSystemUi) maxOf(autoLockSeconds, SYSTEM_UI_GRACE_SECONDS) else autoLockSeconds
        keepUnlockedForSystemUi = false
        backgroundedAt = null
        if (since != null && SystemClock.elapsedRealtime() - since >= allowed * 1000L) lock()
    }

    /** "Forgot passcode": the only way back in is to erase the vault. */
    fun resetEverything() {
        vault.eraseAll()
        passcode.clear()
        failedAttempts = 0
        lockedUntil = 0
        codeLength = 6
        phase = Phase.Setup
    }

    override fun onCleared() {
        phone.stop()
    }

    companion object {
        const val FREE_ATTEMPTS = 5
        const val SYSTEM_UI_GRACE_SECONDS = 300
    }
}
