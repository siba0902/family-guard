package com.familyguard.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.familyguard.app.databinding.ActivityContentFilterBinding

/**
 * Explains how to block adult/unsafe sites across the whole phone using Android's
 * built-in Private DNS (no VPN, no extra app, works in every browser and app).
 */
class ContentFilterActivity : AppCompatActivity() {

    private lateinit var b: ActivityContentFilterBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityContentFilterBinding.inflate(layoutInflater)
        setContentView(b.root)

        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        b.tvDns1.text = DNS_CLOUDFLARE
        b.tvDns2.text = DNS_CLEANBROWSING
        b.btnCopy1.setOnClickListener { copy(DNS_CLOUDFLARE) }
        b.btnCopy2.setOnClickListener { copy(DNS_CLEANBROWSING) }
        b.btnOpenDns.setOnClickListener { openPrivateDnsSettings() }
    }

    private fun copy(text: String) {
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText("dns", text))
        Toast.makeText(this, getString(R.string.copied, text), Toast.LENGTH_SHORT).show()
    }

    private fun openPrivateDnsSettings() {
        // Try the direct Private DNS page; fall back to general settings.
        val direct = Intent("android.settings.PRIVATE_DNS_SETTINGS")
        try {
            startActivity(direct)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }
    }

    companion object {
        const val DNS_CLOUDFLARE = "family.cloudflare-dns.com"
        const val DNS_CLEANBROWSING = "family-filter-dns.cleanbrowsing.org"
    }
}
