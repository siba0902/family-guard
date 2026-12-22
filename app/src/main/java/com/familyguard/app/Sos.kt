package com.familyguard.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telephony.SmsManager
import androidx.core.content.ContextCompat

/**
 * Gets the phone's location and texts a Google Maps link to the parent number.
 * Works with no Google Play Services and no server — just GPS/network + SMS.
 */
object Sos {

    sealed class Result {
        data class Sent(val mapsUrl: String) : Result()
        data class Error(val message: String) : Result()
    }

    fun hasLocationPermission(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    fun hasSmsPermission(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Tries for a fresh fix, falls back to the last known location, then sends the SMS.
     * [prefix] is placed before the link (e.g. "SOS from the phone" or "Location update").
     * [onResult] is always called on the main thread.
     */
    fun sendLocation(ctx: Context, prefix: String, onResult: (Result) -> Unit) {
        val prefs = Prefs(ctx)
        val phone = prefs.parentPhone
        if (phone.isBlank()) {
            onResult(Result.Error(ctx.getString(R.string.sos_no_number)))
            return
        }
        if (!hasLocationPermission(ctx)) {
            onResult(Result.Error(ctx.getString(R.string.sos_need_location)))
            return
        }
        if (!hasSmsPermission(ctx)) {
            onResult(Result.Error(ctx.getString(R.string.sos_need_sms)))
            return
        }

        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val main = Handler(Looper.getMainLooper())
        var done = false

        fun finishWith(loc: Location?) {
            if (done) return
            done = true
            if (loc == null) {
                onResult(Result.Error(ctx.getString(R.string.sos_no_fix)))
                return
            }
            val url = "https://maps.google.com/?q=${loc.latitude},${loc.longitude}"
            val body = "$prefix\n$url\n(±${loc.accuracy.toInt()} m)"
            try {
                smsManager(ctx).divideMessage(body).let { parts ->
                    smsManager(ctx).sendMultipartTextMessage(phone, null, parts, null, null)
                }
                onResult(Result.Sent(url))
            } catch (e: Exception) {
                onResult(Result.Error(ctx.getString(R.string.sos_sms_failed)))
            }
        }

        // Best last-known fix as a fallback, in case a fresh one times out.
        val lastKnown: Location? = try {
            listOfNotNull(
                safeLast(lm, LocationManager.GPS_PROVIDER),
                safeLast(lm, LocationManager.NETWORK_PROVIDER),
                if (Build.VERSION.SDK_INT >= 31) safeLast(lm, LocationManager.FUSED_PROVIDER) else null,
            ).maxByOrNull { it.time }
        } catch (_: Exception) {
            null
        }

        // Ask for one fresh fix; if nothing arrives in time, use last-known.
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                val provider = when {
                    lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                    lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                    else -> null
                }
                if (provider != null) {
                    lm.getCurrentLocation(
                        provider,
                        null,
                        ContextCompat.getMainExecutor(ctx),
                    ) { loc -> finishWith(loc ?: lastKnown) }
                } else {
                    finishWith(lastKnown)
                }
            } else {
                @Suppress("DEPRECATION")
                lm.requestSingleUpdate(
                    LocationManager.GPS_PROVIDER,
                    { loc -> finishWith(loc) },
                    Looper.getMainLooper(),
                )
            }
        } catch (_: SecurityException) {
            finishWith(lastKnown)
        } catch (_: Exception) {
            finishWith(lastKnown)
        }

        // Safety net: don't wait forever for a fix.
        main.postDelayed({ finishWith(lastKnown) }, FIX_TIMEOUT_MS)
    }

    private fun safeLast(lm: LocationManager, provider: String): Location? = try {
        @Suppress("MissingPermission")
        lm.getLastKnownLocation(provider)
    } catch (_: Exception) {
        null
    }

    private fun smsManager(ctx: Context): SmsManager =
        if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java)
        else @Suppress("DEPRECATION") SmsManager.getDefault()

    private const val FIX_TIMEOUT_MS = 15_000L
}
