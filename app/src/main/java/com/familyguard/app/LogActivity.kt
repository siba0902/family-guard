package com.familyguard.app

import android.Manifest
import android.content.pm.PackageManager
import android.database.Cursor
import android.os.Bundle
import android.provider.CallLog
import android.provider.Telephony
import android.text.format.DateUtils
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.familyguard.app.databinding.ActivityLogBinding

/**
 * Parent-only viewer for the recent call log or SMS log on this phone.
 * Read-only. Needs READ_CALL_LOG or READ_SMS, requested at runtime.
 */
class LogActivity : AppCompatActivity() {

    private lateinit var b: ActivityLogBinding
    private var mode: String = MODE_CALLS

    private val askPerm =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) load() else b.tvLog.text = getString(R.string.log_denied)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityLogBinding.inflate(layoutInflater)
        setContentView(b.root)
        mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_CALLS

        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        b.tvLogTitle.setText(if (mode == MODE_SMS) R.string.sms_log else R.string.call_log)

        val perm = if (mode == MODE_SMS) Manifest.permission.READ_SMS else Manifest.permission.READ_CALL_LOG
        if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) {
            load()
        } else {
            askPerm.launch(perm)
        }
    }

    private fun load() {
        val text = try {
            if (mode == MODE_SMS) readSms() else readCalls()
        } catch (e: SecurityException) {
            getString(R.string.log_denied)
        } catch (e: Exception) {
            getString(R.string.log_error)
        }
        b.tvLog.text = text.ifBlank { getString(R.string.log_empty) }
    }

    private fun readCalls(): String {
        val cols = arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION)
        contentResolver.query(CallLog.Calls.CONTENT_URI, cols, null, null, "${CallLog.Calls.DATE} DESC")
            ?.use { c -> return formatCalls(c) }
        return ""
    }

    private fun formatCalls(c: Cursor): String {
        val sb = StringBuilder()
        var n = 0
        val iNum = c.getColumnIndex(CallLog.Calls.NUMBER)
        val iName = c.getColumnIndex(CallLog.Calls.CACHED_NAME)
        val iType = c.getColumnIndex(CallLog.Calls.TYPE)
        val iDate = c.getColumnIndex(CallLog.Calls.DATE)
        val iDur = c.getColumnIndex(CallLog.Calls.DURATION)
        while (c.moveToNext() && n < MAX_ROWS) {
            val num = c.getString(iNum) ?: "?"
            val name = c.getString(iName)
            val type = when (c.getInt(iType)) {
                CallLog.Calls.INCOMING_TYPE -> getString(R.string.call_in)
                CallLog.Calls.OUTGOING_TYPE -> getString(R.string.call_out)
                CallLog.Calls.MISSED_TYPE -> getString(R.string.call_missed)
                CallLog.Calls.REJECTED_TYPE -> getString(R.string.call_rejected)
                else -> ""
            }
            val who = if (!name.isNullOrBlank()) "$name ($num)" else num
            val dur = c.getLong(iDur)
            sb.append("$type  $who\n")
                .append("   ${relTime(c.getLong(iDate))} · ${dur}s\n\n")
            n++
        }
        return sb.toString()
    }

    private fun readSms(): String {
        val cols = arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE)
        contentResolver.query(Telephony.Sms.CONTENT_URI, cols, null, null, "${Telephony.Sms.DATE} DESC")
            ?.use { c -> return formatSms(c) }
        return ""
    }

    private fun formatSms(c: Cursor): String {
        val sb = StringBuilder()
        var n = 0
        val iAddr = c.getColumnIndex(Telephony.Sms.ADDRESS)
        val iBody = c.getColumnIndex(Telephony.Sms.BODY)
        val iDate = c.getColumnIndex(Telephony.Sms.DATE)
        val iType = c.getColumnIndex(Telephony.Sms.TYPE)
        while (c.moveToNext() && n < MAX_ROWS) {
            val addr = c.getString(iAddr) ?: "?"
            val dir = if (c.getInt(iType) == Telephony.Sms.MESSAGE_TYPE_SENT)
                getString(R.string.sms_sent) else getString(R.string.sms_recv)
            val body = (c.getString(iBody) ?: "").replace("\n", " ").take(200)
            sb.append("$dir  $addr  ·  ${relTime(c.getLong(iDate))}\n")
                .append("   $body\n\n")
            n++
        }
        return sb.toString()
    }

    private fun relTime(ms: Long): String =
        DateUtils.getRelativeDateTimeString(this, ms, DateUtils.MINUTE_IN_MILLIS, DateUtils.WEEK_IN_MILLIS, 0).toString()

    companion object {
        const val EXTRA_MODE = "mode"
        const val MODE_CALLS = "calls"
        const val MODE_SMS = "sms"
        private const val MAX_ROWS = 200
    }
}
