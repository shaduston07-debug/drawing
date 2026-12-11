package com.mangashaduston.vaultgallery

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Keeps only a salted PBKDF2 hash of the passcode, never the code itself,
 * in the app's private storage (excluded from backups).
 */
class PasscodeStore(context: Context) {
    private val prefs = context.getSharedPreferences("lock", Context.MODE_PRIVATE)

    val hasPasscode: Boolean get() = prefs.contains(KEY_HASH)
    val length: Int get() = prefs.getInt(KEY_LENGTH, 6)

    var failedAttempts: Int
        get() = prefs.getInt(KEY_FAILED, 0)
        set(value) = prefs.edit().putInt(KEY_FAILED, value).apply()

    /** Wall-clock millis until which the keypad is paused; 0 if not paused. */
    var lockedUntil: Long
        get() = prefs.getLong(KEY_LOCKED_UNTIL, 0)
        set(value) = prefs.edit().putLong(KEY_LOCKED_UNTIL, value).apply()

    var autoLockSeconds: Int
        get() = prefs.getInt(KEY_AUTO_LOCK, 0)
        set(value) = prefs.edit().putInt(KEY_AUTO_LOCK, value).apply()

    fun set(code: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = derive(code, salt, ROUNDS)
        prefs.edit()
            .putString(KEY_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
            .putInt(KEY_ROUNDS, ROUNDS)
            .putInt(KEY_LENGTH, code.length)
            .putInt(KEY_FAILED, 0)
            .putLong(KEY_LOCKED_UNTIL, 0)
            .commit()
    }

    fun verify(code: String): Boolean {
        val salt = prefs.getString(KEY_SALT, null)?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return false
        val hash = prefs.getString(KEY_HASH, null)?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return false
        val rounds = prefs.getInt(KEY_ROUNDS, ROUNDS)
        return MessageDigest.isEqual(derive(code, salt, rounds), hash)
    }

    fun clear() {
        prefs.edit()
            .remove(KEY_SALT).remove(KEY_HASH).remove(KEY_ROUNDS).remove(KEY_LENGTH)
            .putInt(KEY_FAILED, 0).putLong(KEY_LOCKED_UNTIL, 0)
            .commit()
    }

    companion object {
        private const val ROUNDS = 100_000
        private const val KEY_SALT = "salt"
        private const val KEY_HASH = "hash"
        private const val KEY_ROUNDS = "rounds"
        private const val KEY_LENGTH = "length"
        private const val KEY_FAILED = "failed"
        private const val KEY_LOCKED_UNTIL = "lockedUntil"
        private const val KEY_AUTO_LOCK = "autoLock"

        fun derive(code: String, salt: ByteArray, rounds: Int): ByteArray {
            val spec = PBEKeySpec(code.toCharArray(), salt, rounds, 256)
            try {
                return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
            }
        }
    }
}
