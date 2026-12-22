package com.familyguard.app

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.familyguard.app.databinding.ActivityParentBinding

/**
 * Parent-only hub: set the parent phone number for SOS/location, choose an
 * auto-location interval, and open the call log, SMS log and content-filter help.
 * MainActivity asks for the parent PIN (if set) before launching this.
 */
class ParentActivity : AppCompatActivity() {

    private lateinit var b: ActivityParentBinding
    private lateinit var prefs: Prefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityParentBinding.inflate(layoutInflater)
        setContentView(b.root)
        prefs = Prefs(this)

        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        b.etParentPhone.setText(prefs.parentPhone)
        b.etLocEvery.setText(prefs.locationEveryMin.toString())

        b.btnSaveParent.setOnClickListener { save() }
        b.btnCallLog.setOnClickListener { openLog(LogActivity.MODE_CALLS) }
        b.btnSmsLog.setOnClickListener { openLog(LogActivity.MODE_SMS) }
        b.btnContentFilter.setOnClickListener {
            startActivity(Intent(this, ContentFilterActivity::class.java))
        }
    }

    private fun save() {
        val phone = b.etParentPhone.text?.toString()?.trim().orEmpty()
        val every = b.etLocEvery.text?.toString()?.trim()?.toIntOrNull()
        if (phone.length < 7) {
            b.etParentPhone.error = getString(R.string.err_phone)
            return
        }
        if (every == null || every !in 0..1440) {
            b.etLocEvery.error = getString(R.string.err_loc_every)
            return
        }
        prefs.parentPhone = phone
        prefs.locationEveryMin = every
        Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
    }

    private fun openLog(mode: String) {
        startActivity(Intent(this, LogActivity::class.java).putExtra(LogActivity.EXTRA_MODE, mode))
    }
}
