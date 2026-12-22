package com.familyguard.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.familyguard.app.databinding.ActivityMainBinding
import com.familyguard.app.databinding.DialogPinBinding

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var prefs: Prefs
    private val appBoxes = linkedMapOf<String, MaterialCheckBox>()

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }

    private val sosPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            // Whether granted or not, try to send; Sos reports a clear message if a permission is missing.
            sendSosNow()
        }

    /** Values from the settings form, checked but not yet saved. */
    private data class Form(
        val limitType: Int,
        val limit: Int,
        val secPerReel: Int,
        val breakMinutes: Int,
        val strict: Boolean,
        val apps: Map<String, Boolean>,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        prefs = Prefs(this)

        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        Platforms.ALL.forEach { p ->
            val cb = MaterialCheckBox(this).apply { text = p.label }
            b.appsContainer.addView(cb)
            appBoxes[p.pkg] = cb
        }

        b.btnUsage.setOnClickListener { askUsageAccess() }
        b.btnOverlay.setOnClickListener { askOverlay() }
        b.btnNotif.setOnClickListener { askNotifications() }
        b.btnBattery.setOnClickListener { askBattery() }
        b.swProtection.setOnClickListener { onProtectionToggled() }
        b.btnSos.setOnClickListener { onSosClicked() }
        b.btnParentTools.setOnClickListener { openParentTools() }

        b.rgLimitType.setOnCheckedChangeListener { _, _ -> updateLimitFields() }
        b.btnSave.setOnClickListener { onSaveClicked() }
        b.btnReset.setOnClickListener { onResetClicked() }
        b.btnSetPin.setOnClickListener {
            if (prefs.hasPin) askPin(R.string.enter_current_pin) { askNewPin() } else askNewPin()
        }
        b.btnRemovePin.setOnClickListener {
            askPin(R.string.enter_current_pin) {
                prefs.clearPin()
                toast(getString(R.string.pin_removed))
                refresh()
            }
        }

        loadSettings()
    }

    override fun onResume() {
        super.onResume()
        // Keep the service running whenever protection is on (e.g. after ColorOS stopped it).
        if (prefs.enabled && Perms.allGranted(this)) GuardService.start(this)
        refresh()
    }

    // ------------------------------------------------------------------ setup

    private fun askUsageAccess() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.usage_title)
            .setMessage(R.string.usage_body)
            .setPositiveButton(R.string.continue_) { _, _ ->
                openSettings(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
            .setNegativeButton(R.string.not_now, null)
            .show()
    }

    private fun askOverlay() {
        toast(getString(R.string.overlay_body_hint))
        openSettings(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        )
    }

    private fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openSettings(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
        }
    }

    @SuppressLint("BatteryLife")
    private fun askBattery() {
        val direct = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName")
        )
        if (!openSettings(direct)) openSettings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }

    private fun openSettings(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: Exception) {
        try {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        } catch (_: Exception) {
        }
        false
    }

    private fun onProtectionToggled() {
        val wantOn = b.swProtection.isChecked
        b.swProtection.isChecked = prefs.enabled // undo until confirmed

        if (wantOn) {
            if (!Perms.allGranted(this)) {
                toast(getString(R.string.need_perms))
                return
            }
            prefs.enabled = true
            GuardService.start(this)
            if (!Perms.hasNotifications(this)) askNotifications()
            refresh()
        } else {
            val turnOff = {
                prefs.enabled = false
                GuardService.stop(this)
                refresh()
            }
            if (prefs.hasPin) askPin(R.string.pin_to_turn_off) { turnOff() } else turnOff()
        }
    }

    // ------------------------------------------------------------------ UI

    private fun loadSettings() {
        if (prefs.limitType == Prefs.LIMIT_MINUTES) b.rbMinutes.isChecked = true else b.rbReels.isChecked = true
        b.etLimit.setText(prefs.limitValue.toString())
        b.etSecPerReel.setText(prefs.secondsPerReel.toString())
        b.etBreak.setText(prefs.breakMinutes.toString())
        b.swStrict.isChecked = prefs.strict
        appBoxes.forEach { (pkg, cb) -> cb.isChecked = prefs.isAppEnabled(pkg) }
        updateLimitFields()
    }

    private fun updateLimitFields() {
        val reels = b.rbReels.isChecked
        b.tilLimit.hint = getString(if (reels) R.string.hint_limit_reels else R.string.hint_limit_min)
        b.tilSecPerReel.isVisible = reels
    }

    private fun refresh() {
        // Setup
        val usage = Perms.hasUsageAccess(this)
        val overlay = Perms.hasOverlay(this)
        val notif = Perms.hasNotifications(this)
        val battery = Perms.ignoresBatteryOptimization(this)
        b.btnUsage.setText(if (usage) R.string.perm_usage_ok else R.string.perm_usage_ask)
        b.btnOverlay.setText(if (overlay) R.string.perm_overlay_ok else R.string.perm_overlay_ask)
        b.btnNotif.setText(if (notif) R.string.perm_notif_ok else R.string.perm_notif_ask)
        b.btnBattery.setText(if (battery) R.string.perm_battery_ok else R.string.perm_battery_ask)

        val on = prefs.enabled && usage && overlay
        b.swProtection.isChecked = prefs.enabled
        b.tvStatus.setText(if (on) R.string.status_on else R.string.status_off)
        b.tvStatusHint.setText(if (on) R.string.status_on_hint else R.string.status_off_hint)

        // Today
        prefs.ensureToday()
        val blocked = prefs.isBlockedNow()
        val session = prefs.sessionMs
        val limitMs = prefs.limitMs.coerceAtLeast(1L)

        b.tvCount.text = prefs.progressText(this)
        b.progress.max = 1000
        b.progress.setProgressCompat(((session * 1000) / limitMs).toInt().coerceIn(0, 1000), true)
        b.tvEstimate.text = getString(
            R.string.estimate_fmt,
            Prefs.formatMinutes(session),
            prefs.estReels(session),
            prefs.secondsPerReel,
        )

        b.tvBlock.isVisible = blocked
        if (blocked) {
            b.tvBlock.text = getString(R.string.blocked_until, Prefs.formatUntil(this, prefs.blockedUntil))
        }

        val perApp = Platforms.ALL.mapNotNull { p ->
            prefs.todayMs(p.pkg).takeIf { it >= 60_000L }?.let { "${p.label}: ${Prefs.formatMinutes(it)}" }
        }
        b.tvBreakdown.text = if (prefs.todayTotalMs < 60_000L) {
            getString(R.string.no_reels_yet)
        } else {
            getString(R.string.today_total, Prefs.formatMinutes(prefs.todayTotalMs)) +
                "\n" + perApp.joinToString("\n")
        }

        // Parent lock
        val hasPin = prefs.hasPin
        b.tvPinStatus.setText(if (hasPin) R.string.pin_status_on else R.string.pin_status_off)
        b.btnSetPin.setText(if (hasPin) R.string.change_pin else R.string.set_pin)
        b.btnRemovePin.isVisible = hasPin

        // Strict mode without a PIN: nobody can unlock during a break.
        val hardLocked = isHardLocked()
        b.btnReset.isEnabled = !hardLocked
        b.btnSave.isEnabled = !hardLocked
        b.tvLocked.isVisible = hardLocked
        b.btnReset.setText(if (blocked && hasPin) R.string.reset_with_pin else R.string.reset_counter)
    }

    private fun isHardLocked() = prefs.strict && !prefs.hasPin && prefs.isBlockedNow()

    // ---------------------------------------------------------------- settings

    private fun readForm(): Form? {
        b.etLimit.error = null
        b.etSecPerReel.error = null
        b.etBreak.error = null

        val limit = b.etLimit.text?.toString()?.trim()?.toIntOrNull()
        if (limit == null || limit !in 1..500) {
            b.etLimit.error = getString(R.string.err_limit)
            return null
        }
        val sec = b.etSecPerReel.text?.toString()?.trim()?.toIntOrNull()
        if (sec == null || sec !in 5..120) {
            b.etSecPerReel.error = getString(R.string.err_sec)
            return null
        }
        val brk = b.etBreak.text?.toString()?.trim()?.toIntOrNull()
        if (brk == null || brk !in 0..1440) {
            b.etBreak.error = getString(R.string.err_break)
            return null
        }
        return Form(
            limitType = if (b.rbMinutes.isChecked) Prefs.LIMIT_MINUTES else Prefs.LIMIT_REELS,
            limit = limit,
            secPerReel = sec,
            breakMinutes = brk,
            strict = b.swStrict.isChecked,
            apps = appBoxes.mapValues { it.value.isChecked },
        )
    }

    private fun onSaveClicked() {
        if (isHardLocked()) {
            toast(getString(R.string.strict_locked))
            loadSettings()
            return
        }
        val form = readForm() ?: return
        if (prefs.hasPin) askPin(R.string.pin_to_save) { applyForm(form) } else applyForm(form)
    }

    private fun applyForm(f: Form) {
        prefs.limitType = f.limitType
        prefs.limitValue = f.limit
        prefs.secondsPerReel = f.secPerReel
        prefs.breakMinutes = f.breakMinutes
        prefs.strict = f.strict
        f.apps.forEach { (pkg, on) -> prefs.setAppEnabled(pkg, on) }
        toast(getString(R.string.saved))
        refresh()
    }

    // ------------------------------------------------------------------- reset

    private fun onResetClicked() {
        val blocked = prefs.isBlockedNow()
        when {
            blocked && prefs.hasPin -> askPin(R.string.pin_to_reset) { doReset() }
            blocked && prefs.strict -> toast(getString(R.string.strict_locked))
            prefs.hasPin -> askPin(R.string.pin_to_save) { doReset() }
            else -> MaterialAlertDialogBuilder(this)
                .setTitle(R.string.reset_title)
                .setMessage(R.string.reset_body)
                .setPositiveButton(R.string.reset) { _, _ -> doReset() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun doReset() {
        prefs.resetSession()
        toast(getString(R.string.reset_done))
        refresh()
    }

    // --------------------------------------------------------------- parent PIN

    /** Asks for the parent PIN and runs [onOk] only if it is correct. */
    private fun askPin(titleRes: Int, onOk: () -> Unit) {
        if (System.currentTimeMillis() < prefs.pinLockedUntil) {
            showLockedOut()
            return
        }
        val d = DialogPinBinding.inflate(layoutInflater)
        d.tilPin.hint = getString(R.string.hint_parent_pin)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(titleRes)
            .setView(d.root)
            .setPositiveButton(R.string.unlock, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                when (prefs.checkPin(d.etPin.text?.toString().orEmpty())) {
                    Prefs.PinResult.OK -> {
                        dialog.dismiss()
                        onOk()
                    }
                    Prefs.PinResult.WRONG -> {
                        d.tilPin.error = getString(R.string.pin_wrong)
                        d.etPin.text = null
                    }
                    Prefs.PinResult.LOCKED_OUT -> {
                        dialog.dismiss()
                        showLockedOut()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun askNewPin() {
        val d = DialogPinBinding.inflate(layoutInflater)
        d.tilPin.hint = getString(R.string.hint_new_pin)
        d.tilPin2.hint = getString(R.string.hint_confirm_pin)
        d.tilPin2.isVisible = true

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.new_pin_title)
            .setView(d.root)
            .setPositiveButton(R.string.set, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pin = d.etPin.text?.toString().orEmpty()
                val pin2 = d.etPin2.text?.toString().orEmpty()
                d.tilPin.error = null
                d.tilPin2.error = null
                when {
                    pin.length !in 4..8 || !pin.all { it.isDigit() } ->
                        d.tilPin.error = getString(R.string.pin_too_short)
                    pin != pin2 ->
                        d.tilPin2.error = getString(R.string.pin_mismatch)
                    else -> {
                        prefs.setPin(pin)
                        dialog.dismiss()
                        toast(getString(R.string.pin_saved))
                        refresh()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showLockedOut() {
        toast(getString(R.string.pin_locked_out, Prefs.formatUntil(this, prefs.pinLockedUntil)))
    }

    // ------------------------------------------------------------------- SOS

    private fun onSosClicked() {
        if (prefs.parentPhone.isBlank()) {
            toast(getString(R.string.sos_set_number_first))
            openParentTools()
            return
        }
        val need = mutableListOf<String>()
        if (!Sos.hasLocationPermission(this)) {
            need += Manifest.permission.ACCESS_FINE_LOCATION
            need += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        if (!Sos.hasSmsPermission(this)) need += Manifest.permission.SEND_SMS
        if (need.isNotEmpty()) {
            sosPermissions.launch(need.toTypedArray())
            return
        }
        sendSosNow()
    }

    private fun sendSosNow() {
        toast(getString(R.string.sos_sending))
        Sos.sendLocation(this, getString(R.string.sos_prefix)) { result ->
            when (result) {
                is Sos.Result.Sent -> toast(getString(R.string.sos_sent))
                is Sos.Result.Error -> toast(result.message)
            }
        }
    }

    // ------------------------------------------------------------ parent tools

    private fun openParentTools() {
        val open = { startActivity(Intent(this, ParentActivity::class.java)) }
        if (prefs.hasPin) askPin(R.string.pin_to_open_parent) { open() } else open()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
