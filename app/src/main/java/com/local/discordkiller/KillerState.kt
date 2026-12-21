package com.local.discordkiller

import android.Manifest
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object KillerState {
    const val DISCORD_PACKAGE = "com.discord"

    private const val PREFS_NAME = "discord_killer_prefs"
    private const val KEY_ARMED_UNTIL_MS = "armed_until_ms"
    private const val KEY_STEP = "step"
    private const val KEY_PENDING_UNLOCK = "pending_unlock"
    private const val KEY_PENDING_UNLOCK_UNTIL_MS = "pending_unlock_until_ms"
    private const val KEY_WAS_LOCKED_BEFORE_KILL = "was_locked_before_kill"
    private const val KEY_UNLOCK_MODE_ACTIVE = "unlock_mode_active"
    private const val KEY_AUTO_UNLOCK_ENABLED = "auto_unlock_enabled"
    private const val KEY_AUTO_UNLOCK_PAUSED_REASON = "auto_unlock_paused_reason"
    private const val KEY_LAST_LOG = "last_log"
    private const val KEY_ALARM_ENABLED = "alarm_enabled"
    private const val KEY_ALARM_HOUR = "alarm_hour"
    private const val KEY_ALARM_MINUTE = "alarm_minute"

    // Generous timeouts to remain reliable on slower Galaxy A/M/Tab models without slowing down flagships
    private const val ARM_DURATION_MS = 18_000L
    private const val UNLOCK_ARM_DURATION_MS = 35_000L
    private const val PENDING_UNLOCK_TTL_MS = 30L * 60L * 1000L // 30 minutes
    private const val TRIGGER_DEBOUNCE_MS = 10_000L

    private const val ALARM_REQUEST_CODE = 5001
    private const val TEST_ALARM_REQUEST_CODE = 5009
    private const val ERROR_CHANNEL_ID = "discord_killer_alerts"
    private const val ERROR_NOTIF_ID = 7001

    // In-memory cache so AccessibilityService.onAccessibilityEvent avoids reading SharedPreferences when idle
    @Volatile
    var armedUntilMsCache: Long = 0L

    @Volatile
    private var triggerLockUntilMs: Long = 0L

    @Volatile
    private var wakeLock: PowerManager.WakeLock? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var testRunnable: Runnable? = null

    @Volatile
    private var testWakeLock: PowerManager.WakeLock? = null

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun initCache(context: Context) {
        armedUntilMsCache = prefs(context).getLong(KEY_ARMED_UNTIL_MS, 0L)
    }

    fun getArmedUntilMs(context: Context): Long = armedUntilMsCache

    private fun setArmedUntilMs(context: Context, value: Long) {
        armedUntilMsCache = value
        prefs(context).edit().putLong(KEY_ARMED_UNTIL_MS, value).apply()
    }

    fun getStep(context: Context): Int = prefs(context).getInt(KEY_STEP, 0)

    fun setStep(context: Context, step: Int) {
        prefs(context).edit().putInt(KEY_STEP, step).apply()
    }

    fun isPendingUnlockValid(context: Context): Boolean {
        val p = prefs(context)
        if (!p.getBoolean(KEY_PENDING_UNLOCK, false)) return false
        val until = p.getLong(KEY_PENDING_UNLOCK_UNTIL_MS, 0L)
        if (System.currentTimeMillis() > until) {
            p.edit()
                .putBoolean(KEY_PENDING_UNLOCK, false)
                .putLong(KEY_PENDING_UNLOCK_UNTIL_MS, 0L)
                .apply()
            return false
        }
        return true
    }

    fun setPendingUnlock(context: Context, pending: Boolean) {
        val until = if (pending) System.currentTimeMillis() + PENDING_UNLOCK_TTL_MS else 0L
        prefs(context).edit()
            .putBoolean(KEY_PENDING_UNLOCK, pending)
            .putLong(KEY_PENDING_UNLOCK_UNTIL_MS, until)
            .apply()
    }

    fun wasLockedBeforeKill(context: Context): Boolean =
        prefs(context).getBoolean(KEY_WAS_LOCKED_BEFORE_KILL, false)

    fun setWasLockedBeforeKill(context: Context, locked: Boolean) {
        prefs(context).edit().putBoolean(KEY_WAS_LOCKED_BEFORE_KILL, locked).apply()
    }

    fun isUnlockModeActive(context: Context): Boolean =
        prefs(context).getBoolean(KEY_UNLOCK_MODE_ACTIVE, false)

    fun setUnlockModeActive(context: Context, active: Boolean) {
        prefs(context).edit().putBoolean(KEY_UNLOCK_MODE_ACTIVE, active).apply()
    }

    fun isAutoUnlockEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_UNLOCK_ENABLED, false)

    fun setAutoUnlockEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_UNLOCK_ENABLED, enabled).apply()
    }

    fun getAutoUnlockPausedReason(context: Context): String? =
        prefs(context).getString(KEY_AUTO_UNLOCK_PAUSED_REASON, null)?.takeIf { it.isNotBlank() }

    fun setAutoUnlockPaused(context: Context, reason: String?) {
        prefs(context).edit().putString(KEY_AUTO_UNLOCK_PAUSED_REASON, reason).apply()
    }

    fun getLastLog(context: Context): String =
        prefs(context).getString(KEY_LAST_LOG, "Запусков пока не было.") ?: "Запусков пока не было."

    fun appendLog(context: Context, message: String) {
        val ts = SimpleDateFormat("dd.MM HH:mm:ss", Locale.getDefault()).format(Date())
        val entry = "[$ts] $message"
        val prev = prefs(context).getString(KEY_LAST_LOG, "") ?: ""
        val lines = (listOf(entry) + prev.lines().filter { it.isNotBlank() && it != "Запусков пока не было." }).take(30)
        prefs(context).edit().putString(KEY_LAST_LOG, lines.joinToString("\n")).apply()
    }

    fun isAlarmEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ALARM_ENABLED, false)

    fun setAlarmEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ALARM_ENABLED, enabled).apply()
    }

    fun getAlarmHour(context: Context): Int = prefs(context).getInt(KEY_ALARM_HOUR, 5)

    fun getAlarmMinute(context: Context): Int = prefs(context).getInt(KEY_ALARM_MINUTE, 0)

    fun setAlarmTime(context: Context, hour: Int, minute: Int) {
        val safeHour = hour.coerceIn(0, 23)
        val safeMinute = minute.coerceIn(0, 59)
        prefs(context).edit()
            .putInt(KEY_ALARM_HOUR, safeHour)
            .putInt(KEY_ALARM_MINUTE, safeMinute)
            .apply()
        if (isAlarmEnabled(context)) {
            scheduleNextAlarm(context)
        } else {
            appendLog(context, "Время таймера изменено на ${formatAlarmTime(context)}")
        }
    }

    fun formatAlarmTime(context: Context): String =
        String.format(Locale.getDefault(), "%02d:%02d", getAlarmHour(context), getAlarmMinute(context))

    fun isDiscordInstalled(context: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    DISCORD_PACKAGE,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(DISCORD_PACKAGE, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    fun postErrorNotification(context: Context, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(
            ERROR_CHANNEL_ID,
            "DiscordKiller — предупреждения",
            NotificationManager.IMPORTANCE_HIGH
        )
        nm.createNotificationChannel(ch)
        val openPi = PendingIntent.getActivity(
            context,
            ERROR_NOTIF_ID,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, ERROR_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openPi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        nm.notify(ERROR_NOTIF_ID, notif)
    }

    @Suppress("DEPRECATION")
    fun acquireWakeScreenLock(context: Context, timeoutMs: Long = UNLOCK_ARM_DURATION_MS) {
        try {
            val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as PowerManager
            releaseWakeLock()
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                    PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    PowerManager.ON_AFTER_RELEASE,
                "DiscordKiller:WakeForForceStop"
            )
            wl.setReferenceCounted(false)
            wl.acquire(timeoutMs)
            wakeLock = wl
        } catch (_: Exception) {
        }
    }

    fun releaseWakeLock() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        } finally {
            wakeLock = null
        }
    }

    fun resetArm(context: Context) {
        armedUntilMsCache = 0L
        triggerLockUntilMs = 0L
        prefs(context).edit()
            .putLong(KEY_ARMED_UNTIL_MS, 0L)
            .putInt(KEY_STEP, 0)
            .putBoolean(KEY_PENDING_UNLOCK, false)
            .putLong(KEY_PENDING_UNLOCK_UNTIL_MS, 0L)
            .putBoolean(KEY_UNLOCK_MODE_ACTIVE, false)
            .putBoolean(KEY_WAS_LOCKED_BEFORE_KILL, false)
            .apply()
        releaseWakeLock()
    }

    fun isKeyguardLocked(context: Context): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        return km.isKeyguardLocked
    }

    fun isScreenInteractive(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isInteractive
    }

    private fun preferredLaunchContext(fallback: Context): Context =
        DiscordForceStopService.instance ?: fallback.applicationContext

    fun launchWakeHelper(context: Context, requestDismissKeyguard: Boolean) {
        val launchCtx = preferredLaunchContext(context)
        val wakeIntent = Intent(launchCtx, KillDiscordActivity::class.java).apply {
            putExtra(KillDiscordActivity.EXTRA_WAKE_ONLY, true)
            putExtra(KillDiscordActivity.EXTRA_REQUEST_DISMISS_KEYGUARD, requestDismissKeyguard)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        try {
            launchCtx.startActivity(wakeIntent)
        } catch (e: Exception) {
            appendLog(context, "Не удалось запустить KillDiscordActivity для пробуждения: ${e.message}")
        }
    }

    fun triggerKill(context: Context, sourceTag: String): Boolean {
        val appCtx = context.applicationContext

        if (!isDiscordInstalled(appCtx)) {
            val msg = "Discord ($DISCORD_PACKAGE) не установлен на устройстве — остановка не требуется"
            appendLog(appCtx, "Триггер ($sourceTag): $msg")
            postErrorNotification(appCtx, "DiscordKiller", msg)
            return false
        }

        val now = System.currentTimeMillis()
        // Anti-double-trigger debounce (e.g. Samsung Routine + built-in alarm firing together)
        if (now < triggerLockUntilMs || now < armedUntilMsCache) {
            appendLog(appCtx, "Повторный триггер ($sourceTag) проигнорирован (операция уже идёт)")
            return false
        }
        triggerLockUntilMs = now + TRIGGER_DEBOUNCE_MS

        // Level 1: Immediate call disconnect via NotificationListenerService (works while screen is off & locked)
        val notifResult = DiscordNotificationKillerService.tryDisconnectCall(appCtx)
        appendLog(appCtx, "Триггер ($sourceTag) — $notifResult")

        val wasLocked = isKeyguardLocked(appCtx)
        setWasLockedBeforeKill(appCtx, wasLocked)

        if (wasLocked) {
            val pausedReason = getAutoUnlockPausedReason(appCtx)
            val wantAutoUnlock = isAutoUnlockEnabled(appCtx) &&
                SecureCredentialStore.hasCredential(appCtx) &&
                pausedReason == null
            val svc = DiscordForceStopService.instance

            // Do NOT leak SCREEN_BRIGHT_WAKE_LOCK when locked and auto-unlock is off/paused
            if (wantAutoUnlock && svc != null) {
                if (!isScreenInteractive(appCtx)) {
                    acquireWakeScreenLock(appCtx, UNLOCK_ARM_DURATION_MS)
                }
                setArmedUntilMs(appCtx, now + UNLOCK_ARM_DURATION_MS)
                prefs(appCtx).edit()
                    .putInt(KEY_STEP, 0)
                    .putBoolean(KEY_UNLOCK_MODE_ACTIVE, true)
                    .putBoolean(KEY_PENDING_UNLOCK, false)
                    .putLong(KEY_PENDING_UNLOCK_UNTIL_MS, 0L)
                    .apply()
                appendLog(appCtx, "Уровень 2: запускаю пробуждение и авторазблокировку")
                svc.startAutoUnlockAndKill(sourceTag)
                return true
            } else {
                triggerLockUntilMs = 0L
                setPendingUnlock(appCtx, true)
                val reason = when {
                    pausedReason != null -> "авторазблокировка на паузе ($pausedReason)"
                    !isAutoUnlockEnabled(appCtx) -> "авторазблокировка выключена"
                    !SecureCredentialStore.hasCredential(appCtx) -> "PIN/пароль не задан"
                    else -> "служба AccessibilityService не подключена"
                }
                appendLog(appCtx, "Уровень 2: экран заблокирован ($reason). Остановка выполнится после разблокировки (TTL 30 мин).")
                return true
            }
        }

        if (!isScreenInteractive(appCtx)) {
            acquireWakeScreenLock(appCtx, ARM_DURATION_MS)
        }
        openDiscordSettingsArmed(appCtx, sourceTag, relockAfter = false)
        return true
    }

    fun openDiscordSettingsArmed(context: Context, sourceTag: String, relockAfter: Boolean) {
        if (!isDiscordInstalled(context)) {
            appendLog(context, "Discord ($DISCORD_PACKAGE) не установлен на устройстве")
            if (relockAfter) {
                DiscordForceStopService.instance?.lockScreenNow()
            }
            resetArm(context)
            return
        }

        val now = System.currentTimeMillis()
        setArmedUntilMs(context, now + ARM_DURATION_MS)
        prefs(context).edit()
            .putInt(KEY_STEP, 0)
            .putBoolean(KEY_PENDING_UNLOCK, false)
            .putLong(KEY_PENDING_UNLOCK_UNTIL_MS, 0L)
            .putBoolean(KEY_UNLOCK_MODE_ACTIVE, false)
            .putBoolean(KEY_WAS_LOCKED_BEFORE_KILL, relockAfter)
            .apply()
        appendLog(context, "Открываю настройки Discord ($sourceTag)")

        val launchCtx = preferredLaunchContext(context)
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$DISCORD_PACKAGE")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        try {
            launchCtx.startActivity(intent)
            DiscordForceStopService.instance?.startSettingsPolling()
        } catch (e: Exception) {
            appendLog(context, "Ошибка открытия настроек Discord: ${e.message}")
            postErrorNotification(context, "DiscordKiller: ошибка", "Не удалось открыть настройки Discord: ${e.message}")
            if (relockAfter) {
                DiscordForceStopService.instance?.lockScreenNow()
            }
            resetArm(context)
        }
    }

    fun scheduleNextAlarm(context: Context): Boolean {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
            setAlarmEnabled(context, false)
            appendLog(context, "Включите разрешение «Будильники и напоминания» для работы таймера ОС")
            return false
        }

        val hour = getAlarmHour(context)
        val minute = getAlarmMinute(context)

        val cal = Calendar.getInstance().apply {
            timeInMillis = System.currentTimeMillis()
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }

        val pi = PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            Intent(context, KillAlarmReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val showIntent = PendingIntent.getActivity(
            context,
            ALARM_REQUEST_CODE + 1,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(cal.timeInMillis, showIntent), pi)
            setAlarmEnabled(context, true)
            val ts = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(cal.time)
            appendLog(context, "Таймер ОС включён на $ts")
            true
        } catch (_: SecurityException) {
            setAlarmEnabled(context, false)
            appendLog(context, "Включите разрешение «Будильники и напоминания» для работы таймера ОС")
            false
        }
    }

    private fun releaseTestWakeLock() {
        try {
            testWakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        } finally {
            testWakeLock = null
        }
    }

    fun isOneShotTestScheduled(): Boolean = testRunnable != null

    fun cancelOneShotTest(context: Context? = null) {
        testRunnable?.let { mainHandler.removeCallbacks(it) }
        testRunnable = null
        releaseTestWakeLock()
        if (context != null) {
            appendLog(context, "Отложенный тест отменён")
        }
    }

    fun scheduleOneShotTest(context: Context, delaySeconds: Int = 10): Boolean {
        val appCtx = context.applicationContext
        if (testRunnable != null) {
            return false
        }
        val pm = appCtx.getSystemService(Context.POWER_SERVICE) as PowerManager
        releaseTestWakeLock()
        val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DiscordKiller:OneShotTest")
        wl.setReferenceCounted(false)
        try {
            wl.acquire((delaySeconds + 5) * 1000L)
        } catch (_: Exception) {
        }
        testWakeLock = wl

        val r = Runnable {
            testRunnable = null
            releaseTestWakeLock()
            triggerKill(appCtx, "Тест ($delaySeconds с)")
        }
        testRunnable = r
        mainHandler.postDelayed(r, delaySeconds * 1000L)
        appendLog(appCtx, "Запланирован тест через $delaySeconds с — выключите экран!")
        return true
    }

    fun cancelAlarm(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            Intent(context, KillAlarmReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.cancel(pi)
        setAlarmEnabled(context, false)
        appendLog(context, "Таймер ОС выключен")
    }

    fun isAccessibilityEnabled(context: Context): Boolean {
        val expected = ComponentName(context, DiscordForceStopService::class.java)
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val enabledComponent = ComponentName.unflattenFromString(splitter.next())
            if (enabledComponent != null && enabledComponent == expected) {
                return true
            }
        }
        return false
    }

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val expected = ComponentName(context, DiscordNotificationKillerService::class.java)
        val flat = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false

        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(flat)
        while (splitter.hasNext()) {
            val cn = ComponentName.unflattenFromString(splitter.next())
            if (cn != null && cn == expected) {
                return true
            }
        }
        return false
    }
}
