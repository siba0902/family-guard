package com.familyguard.app

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Runs in the background (with a small ongoing notification) and once a second checks which
 * app is on screen, using Usage access. Time spent in the selected apps is added up; when the
 * limit is reached ReelStop shows its lock screen and sends the user to the Home screen.
 *
 * No Accessibility service is used, so Google Play Protect does not block installing it.
 */
class GuardService : Service() {

    private lateinit var prefs: Prefs
    private lateinit var usm: UsageStatsManager
    private lateinit var pm: PowerManager
    private lateinit var km: KeyguardManager
    private val handler = Handler(Looper.getMainLooper())

    private var currentPkg: String? = null
    private var lastQueryAt = 0L
    private var lastTickAt = 0L
    private var lastEnforceAt = 0L
    private var lastNotifAt = 0L
    private var warned = false

    private var overlay: View? = null
    private val hideOverlayRunnable = Runnable { removeOverlay() }

    private val tick = object : Runnable {
        override fun run() {
            try {
                onTick()
            } catch (_: Throwable) {
            }
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        usm = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager
        pm = getSystemService(POWER_SERVICE) as PowerManager
        km = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        lastQueryAt = System.currentTimeMillis() - 6 * 3_600_000L // find the app already open
        lastTickAt = SystemClock.elapsedRealtime()
        startInForeground()
        handler.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!prefs.enabled) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        removeOverlay()
        super.onDestroy()
    }

    // ------------------------------------------------------------------- loop

    private fun onTick() {
        val nowEl = SystemClock.elapsedRealtime()
        val delta = (nowEl - lastTickAt).coerceIn(0L, 3_000L)
        lastTickAt = nowEl

        if (!prefs.enabled) {
            stopSelf()
            return
        }
        prefs.ensureToday()
        updateForegroundApp()

        // Screen off or locked: nothing is being watched.
        if (!pm.isInteractive || km.isKeyguardLocked) return

        maybeAutoLocation()

        val pkg = currentPkg
        val watched = pkg != null && Platforms.byPackage.containsKey(pkg) && prefs.isAppEnabled(pkg)

        if (prefs.isBlockedNow()) {
            if (watched) enforce()
            maybeUpdateNotification()
            return
        }
        if (!watched) {
            maybeUpdateNotification()
            return
        }

        val session = prefs.addUsage(pkg!!, delta)
        val left = prefs.limitMs - session
        when {
            left <= 0 -> {
                prefs.startBreak()
                warned = false
                enforce(force = true)
                updateNotification()
            }
            left <= WARN_BEFORE_MS -> if (!warned) {
                warned = true
                toast(getString(R.string.warn_almost))
            }
            else -> warned = false
        }
        maybeUpdateNotification()
    }

    /** Sends the location to the parent every [Prefs.locationEveryMin] minutes, while the screen is on. */
    private fun maybeAutoLocation() {
        val every = prefs.locationEveryMin
        if (every <= 0 || prefs.parentPhone.isBlank()) return
        val now = System.currentTimeMillis()
        if (now - prefs.lastAutoLocAt < every * 60_000L) return
        prefs.lastAutoLocAt = now
        try {
            Sos.sendLocation(this, getString(R.string.loc_update_prefix)) { /* best-effort */ }
        } catch (_: Throwable) {
        }
    }

    /** Reads app open/close events since the last check to know which app is on screen. */
    @Suppress("DEPRECATION")
    private fun updateForegroundApp() {
        val now = System.currentTimeMillis()
        // Overlap a little: events are sometimes logged a moment late. Replaying them in order is safe.
        val events = usm.queryEvents(lastQueryAt - 3_000L, now)
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            when (e.eventType) {
                UsageEvents.Event.MOVE_TO_FOREGROUND -> currentPkg = e.packageName
                UsageEvents.Event.MOVE_TO_BACKGROUND ->
                    if (e.packageName == currentPkg) currentPkg = null
            }
        }
        lastQueryAt = now
    }

    // ------------------------------------------------------------- enforcement

    private fun enforce(force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastEnforceAt < ENFORCE_GAP_MS) return
        lastEnforceAt = now

        // Android 15: an app may open the Home screen from the background only while its
        // overlay is visible, so show the lock screen first, then go Home.
        showOverlay()
        handler.postDelayed({ goHome() }, 300)
    }

    private fun goHome() {
        try {
            startActivity(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
        }
    }

    private fun showOverlay() {
        if (!Settings.canDrawOverlays(this)) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        removeOverlay()

        val view = LayoutInflater.from(this).inflate(R.layout.overlay_block, null)
        val body = getString(
            R.string.overlay_body,
            prefs.limitText(this),
            Prefs.formatUntil(this, prefs.blockedUntil),
        )
        view.findViewById<TextView>(R.id.tvOverlayBody).text =
            if (prefs.hasPin) body + "\n\n" + getString(R.string.overlay_parent) else body
        view.findViewById<View>(R.id.btnOverlayOk).setOnClickListener { removeOverlay() }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        try {
            wm.addView(view, lp)
            overlay = view
            handler.postDelayed(hideOverlayRunnable, OVERLAY_SHOW_MS)
        } catch (_: Exception) {
            toast(getString(R.string.overlay_title))
        }
    }

    private fun removeOverlay() {
        handler.removeCallbacks(hideOverlayRunnable)
        val v = overlay ?: return
        overlay = null
        try {
            (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(v)
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------ notification

    private fun startInForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW)
        )
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = if (prefs.isBlockedNow()) {
            getString(R.string.notif_blocked, Prefs.formatUntil(this, prefs.blockedUntil))
        } else {
            getString(R.string.notif_used, prefs.progressText(this))
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_pause)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .build()
    }

    private fun maybeUpdateNotification() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastNotifAt < NOTIF_UPDATE_MS) return
        updateNotification()
    }

    private fun updateNotification() {
        lastNotifAt = SystemClock.elapsedRealtime()
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .notify(NOTIF_ID, buildNotification())
    }

    private fun toast(msg: String) =
        Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show()

    companion object {
        private const val TICK_MS = 1_000L
        private const val ENFORCE_GAP_MS = 2_000L
        private const val OVERLAY_SHOW_MS = 8_000L
        private const val WARN_BEFORE_MS = 60_000L
        private const val NOTIF_UPDATE_MS = 15_000L
        private const val NOTIF_ID = 1
        private const val CHANNEL_ID = "protection"

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, GuardService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, GuardService::class.java))
        }
    }
}
