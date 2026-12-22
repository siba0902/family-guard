package com.familyguard.app

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.util.Base64
import androidx.core.content.edit
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** All settings and counters, stored only on the phone. */
class Prefs(context: Context) {

    private val sp = context.applicationContext
        .getSharedPreferences("familyguard", Context.MODE_PRIVATE)

    // ---- Settings ----
    /** Protection switched on by the user. */
    var enabled: Boolean
        get() = sp.getBoolean(K_ENABLED, false)
        set(v) = sp.edit { putBoolean(K_ENABLED, v) }

    /** LIMIT_MINUTES or LIMIT_REELS. */
    var limitType: Int
        get() = sp.getInt(K_LIMIT_TYPE, LIMIT_REELS)
        set(v) = sp.edit { putInt(K_LIMIT_TYPE, v) }

    /** Minutes, or number of reels, depending on [limitType]. */
    var limitValue: Int
        get() = sp.getInt(K_LIMIT_VALUE, 30)
        set(v) = sp.edit { putInt(K_LIMIT_VALUE, v) }

    /** Average seconds one reel takes, used to estimate reels from viewing time. */
    var secondsPerReel: Int
        get() = sp.getInt(K_SEC_PER_REEL, 20)
        set(v) = sp.edit { putInt(K_SEC_PER_REEL, v) }

    /** Break length after the limit is hit. 0 = blocked for the rest of the day. */
    var breakMinutes: Int
        get() = sp.getInt(K_BREAK, 60)
        set(v) = sp.edit { putInt(K_BREAK, v) }

    var strict: Boolean
        get() = sp.getBoolean(K_STRICT, false)
        set(v) = sp.edit { putBoolean(K_STRICT, v) }

    /** Parent phone number that SOS / location messages are sent to. */
    var parentPhone: String
        get() = sp.getString(K_PARENT_PHONE, "") ?: ""
        set(v) = sp.edit { putString(K_PARENT_PHONE, v.trim()) }

    /** Auto-send location every N minutes. 0 = off (SOS button still works). */
    var locationEveryMin: Int
        get() = sp.getInt(K_LOC_EVERY, 0)
        set(v) = sp.edit { putInt(K_LOC_EVERY, v) }

    /** elapsedRealtime of the last automatic location send, to space them out. */
    var lastAutoLocAt: Long
        get() = sp.getLong(K_LAST_LOC, 0L)
        set(v) = sp.edit { putLong(K_LAST_LOC, v) }

    fun isAppEnabled(pkg: String) = sp.getBoolean("app_$pkg", true)
    fun setAppEnabled(pkg: String, on: Boolean) = sp.edit { putBoolean("app_$pkg", on) }

    val limitMs: Long
        get() = if (limitType == LIMIT_MINUTES) limitValue * 60_000L
        else limitValue.toLong() * secondsPerReel * 1000L

    // ---- Counters ----
    /** Time used towards the limit since the last break / reset / midnight. */
    val sessionMs: Long get() = sp.getLong(K_SESSION, 0L)

    fun todayMs(pkg: String) = sp.getLong("today_$pkg", 0L)
    val todayTotalMs: Long get() = Platforms.ALL.sumOf { todayMs(it.pkg) }

    val blockedUntil: Long get() = sp.getLong(K_BLOCKED, 0L)

    /** Clears counters when the date changes. */
    fun ensureToday() {
        val today = LocalDate.now().toString()
        if (sp.getString(K_DAY, null) == today) return
        sp.edit {
            putString(K_DAY, today)
            putLong(K_SESSION, 0L)
            Platforms.ALL.forEach { remove("today_${it.pkg}") }
        }
    }

    /** Adds viewing time and returns the new session total. */
    fun addUsage(pkg: String, ms: Long): Long {
        val s = sessionMs + ms
        sp.edit {
            putLong(K_SESSION, s)
            putLong("today_$pkg", todayMs(pkg) + ms)
        }
        return s
    }

    fun startBreak() {
        val until = if (breakMinutes > 0) {
            System.currentTimeMillis() + breakMinutes * 60_000L
        } else {
            LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault())
                .toInstant().toEpochMilli()
        }
        sp.edit { putLong(K_BLOCKED, until) }
    }

    /** True while on a break. When the break ends, the session starts again from 0. */
    fun isBlockedNow(): Boolean {
        val until = blockedUntil
        if (until == 0L) return false
        if (System.currentTimeMillis() < until) return true
        sp.edit {
            putLong(K_BLOCKED, 0L)
            putLong(K_SESSION, 0L)
        }
        return false
    }

    fun resetSession() = sp.edit {
        putLong(K_BLOCKED, 0L)
        putLong(K_SESSION, 0L)
    }

    // ---- Display helpers ----
    fun estReels(ms: Long): Long = ms / (secondsPerReel.coerceAtLeast(1) * 1000L)

    /** "12 / 30 reels" or "7 / 15 min" for the current session. */
    fun progressText(ctx: Context): String = if (limitType == LIMIT_MINUTES) {
        ctx.getString(R.string.progress_min, sessionMs / 60_000L, limitValue)
    } else {
        ctx.getString(R.string.progress_reels, estReels(sessionMs), limitValue)
    }

    fun limitText(ctx: Context): String = if (limitType == LIMIT_MINUTES) {
        ctx.getString(R.string.limit_min, limitValue)
    } else {
        ctx.getString(R.string.limit_reels, limitValue)
    }

    // ---- Parent PIN (stored only as a salted PBKDF2 hash, never as plain text) ----
    enum class PinResult { OK, WRONG, LOCKED_OUT }

    val hasPin: Boolean get() = sp.getString(K_PIN_HASH, null) != null

    /** After too many wrong tries, PIN entry is locked until this time. */
    val pinLockedUntil: Long get() = sp.getLong(K_PIN_LOCK, 0L)

    fun setPin(pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        sp.edit {
            putString(K_PIN_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            putString(K_PIN_HASH, hashPin(pin, salt))
            putInt(K_PIN_FAILS, 0)
            putLong(K_PIN_LOCK, 0L)
        }
    }

    fun clearPin() = sp.edit {
        remove(K_PIN_HASH)
        remove(K_PIN_SALT)
        putInt(K_PIN_FAILS, 0)
        putLong(K_PIN_LOCK, 0L)
    }

    fun checkPin(pin: String): PinResult {
        val now = System.currentTimeMillis()
        if (now < pinLockedUntil) return PinResult.LOCKED_OUT
        val saltB64 = sp.getString(K_PIN_SALT, null) ?: return PinResult.OK
        val stored = sp.getString(K_PIN_HASH, null) ?: return PinResult.OK

        val salt = Base64.decode(saltB64, Base64.NO_WRAP)
        val ok = MessageDigest.isEqual(hashPin(pin, salt).toByteArray(), stored.toByteArray())
        if (ok) {
            sp.edit { putInt(K_PIN_FAILS, 0) }
            return PinResult.OK
        }
        val fails = sp.getInt(K_PIN_FAILS, 0) + 1
        if (fails >= MAX_PIN_TRIES) {
            sp.edit {
                putInt(K_PIN_FAILS, 0)
                putLong(K_PIN_LOCK, now + PIN_LOCKOUT_MS)
            }
            return PinResult.LOCKED_OUT
        }
        sp.edit { putInt(K_PIN_FAILS, fails) }
        return PinResult.WRONG
    }

    private fun hashPin(pin: String, salt: ByteArray): String {
        val spec = PBEKeySpec(pin.toCharArray(), salt, 20_000, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return Base64.encodeToString(key, Base64.NO_WRAP)
    }

    companion object {
        const val LIMIT_MINUTES = 0
        const val LIMIT_REELS = 1

        const val MAX_PIN_TRIES = 5
        private const val PIN_LOCKOUT_MS = 5 * 60_000L

        private const val K_ENABLED = "enabled"
        private const val K_LIMIT_TYPE = "limit_type"
        private const val K_LIMIT_VALUE = "limit_value"
        private const val K_SEC_PER_REEL = "sec_per_reel"
        private const val K_BREAK = "break_minutes"
        private const val K_STRICT = "strict"
        private const val K_PARENT_PHONE = "parent_phone"
        private const val K_LOC_EVERY = "loc_every_min"
        private const val K_LAST_LOC = "last_auto_loc"
        private const val K_SESSION = "session_ms"
        private const val K_BLOCKED = "blocked_until"
        private const val K_DAY = "day"
        private const val K_PIN_HASH = "pin_hash"
        private const val K_PIN_SALT = "pin_salt"
        private const val K_PIN_FAILS = "pin_fails"
        private const val K_PIN_LOCK = "pin_locked_until"

        fun formatUntil(ctx: Context, ms: Long): String {
            val time = DateFormat.getTimeFormat(ctx).format(Date(ms))
            return if (DateUtils.isToday(ms)) ctx.getString(R.string.at_time, time)
            else ctx.getString(R.string.tomorrow_at, time)
        }

        fun formatMinutes(ms: Long): String {
            val min = ms / 60_000L
            return if (min < 60) "$min min" else "${min / 60} h ${min % 60} min"
        }
    }
}
