package com.local.discordkiller

import android.Manifest
import android.app.AlarmManager
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var pausedBanner: TextView
    private lateinit var discordMissingBanner: TextView
    private lateinit var accStatusText: TextView
    private lateinit var notifStatusText: TextView
    private lateinit var sysPermsText: TextView
    private lateinit var credStatusText: TextView
    private lateinit var alarmTimeText: TextView
    private lateinit var logText: TextView
    private lateinit var alarmSwitch: Switch
    private lateinit var autoUnlockSwitch: Switch
    private lateinit var pinInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        KillerState.initCache(this)

        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(18), px(28), px(18), px(28))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        root.addView(TextView(this).apply {
            text = "DiscordKiller"
            textSize = 25f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, px(2))
        })
        root.addView(TextView(this).apply {
            text = "Для Samsung Galaxy (One UI), без root и Knox"
            textSize = 12.5f
            setTextColor(Color.parseColor("#757575"))
            setPadding(0, 0, 0, px(8))
        })

        // Warning banner if Discord is not installed
        discordMissingBanner = TextView(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#E65100"))
            setTextColor(Color.WHITE)
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(px(12), px(10), px(12), px(10))
            text = "Discord (com.discord) не найден на этом устройстве. Установите Discord, чтобы использовать автоостановку."
        }
        root.addView(discordMissingBanner)

        // Red warning banner if auto-unlock fuse paused
        pausedBanner = TextView(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#B71C1C"))
            setTextColor(Color.WHITE)
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(px(12), px(10), px(12), px(10))
        }
        val bannerParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = px(6) }
        root.addView(pausedBanner, bannerParams)

        // Status 1: AccessibilityService
        accStatusText = TextView(this).apply {
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, px(10), 0, px(4))
        }
        root.addView(accStatusText)
        root.addView(Button(this).apply {
            text = "1. Спец. возможности (Accessibility)"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })

        // Status 2: NotificationListenerService
        notifStatusText = TextView(this).apply {
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, px(10), 0, px(4))
        }
        root.addView(notifStatusText)
        root.addView(Button(this).apply {
            text = "2. Доступ к уведомлениям (Уровень 1)"
            setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        })

        // System permissions status block
        sysPermsText = TextView(this).apply {
            textSize = 12.5f
            setBackgroundColor(Color.parseColor("#18888888"))
            setPadding(px(10), px(8), px(10), px(8))
        }
        val sysParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = px(12); bottomMargin = px(6) }
        root.addView(sysPermsText, sysParams)

        val sysRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sysRow1.addView(Button(this).apply {
            text = "Батарея"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = px(4) }
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                }
            }
        })
        sysRow1.addView(Button(this).apply {
            text = "Будильники"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = px(4) }
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
                } else {
                    Toast.makeText(this@MainActivity, "На этой версии Android разрешение не требуется", Toast.LENGTH_SHORT).show()
                }
            }
        })
        root.addView(sysRow1)

        val sysRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sysRow2.addView(Button(this).apply {
            text = "Поверх окон"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = px(4) }
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        })
        sysRow2.addView(Button(this).apply {
            text = "Уведомления"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = px(4) }
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ActivityCompat.requestPermissions(this@MainActivity, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
                } else {
                    Toast.makeText(this@MainActivity, "На этой версии Android разрешение выдаётся автоматически", Toast.LENGTH_SHORT).show()
                }
            }
        })
        root.addView(sysRow2)

        // Level 2: Auto-unlock & Keystore PIN/password
        autoUnlockSwitch = Switch(this).apply {
            text = "Авторазблокировка экрана для полной остановки Discord"
            textSize = 14.5f
            setPadding(0, px(16), 0, px(6))
            isChecked = KillerState.isAutoUnlockEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, isChecked ->
                KillerState.setAutoUnlockEnabled(this@MainActivity, isChecked)
                KillerState.setAutoUnlockPaused(this@MainActivity, null)
                if (isChecked && !SecureCredentialStore.hasCredential(this@MainActivity)) {
                    Toast.makeText(this@MainActivity, "Введите и сохраните PIN или пароль ниже", Toast.LENGTH_SHORT).show()
                }
                refreshUi()
            }
        }
        root.addView(autoUnlockSwitch)

        credStatusText = TextView(this).apply {
            textSize = 12.5f
            setPadding(0, 0, 0, px(4))
        }
        root.addView(credStatusText)

        pinInput = EditText(this).apply {
            hint = "PIN или пароль экрана (только локально)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
        }
        root.addView(pinInput)

        val credBtnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        credBtnRow.addView(Button(this).apply {
            text = "Сохранить"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = px(6) }
            setOnClickListener {
                val secret = pinInput.text?.toString() ?: ""
                if (secret.isEmpty()) {
                    Toast.makeText(this@MainActivity, "Поле пустое", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val ok = SecureCredentialStore.saveCredential(this@MainActivity, secret)
                pinInput.text?.clear()
                if (ok) {
                    KillerState.setAutoUnlockPaused(this@MainActivity, null)
                    KillerState.appendLog(this@MainActivity, "PIN/пароль сохранён (Android Keystore)")
                    Toast.makeText(this@MainActivity, "Сохранено (зашифровано)", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@MainActivity, "Ошибка сохранения в Keystore", Toast.LENGTH_SHORT).show()
                }
                refreshUi()
            }
        })
        credBtnRow.addView(Button(this).apply {
            text = "Очистить"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = px(6) }
            setOnClickListener {
                SecureCredentialStore.clearCredential(this@MainActivity)
                KillerState.setAutoUnlockPaused(this@MainActivity, null)
                pinInput.text?.clear()
                KillerState.appendLog(this@MainActivity, "PIN/пароль удалён")
                Toast.makeText(this@MainActivity, "Очищено", Toast.LENGTH_SHORT).show()
                refreshUi()
            }
        })
        root.addView(credBtnRow)

        // Built-in OS Timer with TimePickerDialog
        alarmSwitch = Switch(this).apply {
            text = "Встроенный таймер ОС"
            textSize = 14.5f
            setPadding(0, px(16), 0, px(4))
            isChecked = KillerState.isAlarmEnabled(this@MainActivity)
            setOnCheckedChangeListener { buttonView, isChecked ->
                if (!buttonView.isPressed) return@setOnCheckedChangeListener
                if (isChecked) {
                    val scheduled = KillerState.scheduleNextAlarm(this@MainActivity)
                    if (!scheduled) {
                        buttonView.isChecked = false
                        Toast.makeText(
                            this@MainActivity,
                            "Включите разрешение \"Будильники и напоминания\"",
                            Toast.LENGTH_LONG
                        ).show()
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            try {
                                startActivity(
                                    Intent(
                                        Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                        Uri.parse("package:$packageName")
                                    )
                                )
                            } catch (_: Exception) {
                            }
                        }
                    }
                } else {
                    KillerState.cancelAlarm(this@MainActivity)
                }
                refreshUi()
            }
        }
        root.addView(alarmSwitch)

        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, px(6))
        }
        alarmTimeText = TextView(this).apply {
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        timeRow.addView(alarmTimeText)
        timeRow.addView(Button(this).apply {
            text = "Изменить время"
            setOnClickListener {
                val curH = KillerState.getAlarmHour(this@MainActivity)
                val curM = KillerState.getAlarmMinute(this@MainActivity)
                TimePickerDialog(
                    this@MainActivity,
                    { _, hourOfDay, minute ->
                        KillerState.setAlarmTime(this@MainActivity, hourOfDay, minute)
                        Toast.makeText(
                            this@MainActivity,
                            "Время таймера: ${KillerState.formatAlarmTime(this@MainActivity)}",
                            Toast.LENGTH_SHORT
                        ).show()
                        refreshUi()
                    },
                    curH,
                    curM,
                    true
                ).show()
            }
        })
        root.addView(timeRow)

        // Test buttons
        val testParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = px(10) }
        root.addView(Button(this).apply {
            text = "3. Тест: убить Discord сейчас"
            setOnClickListener {
                val started = KillerState.triggerKill(this@MainActivity, "Ручной тест")
                if (!started && !KillerState.isDiscordInstalled(this@MainActivity)) {
                    Toast.makeText(this@MainActivity, "Discord не установлен на устройстве", Toast.LENGTH_LONG).show()
                }
                refreshUi()
            }
        }, testParams)

        root.addView(Button(this).apply {
            text = "Тест через 10 сек (выключите экран)"
            setOnClickListener {
                if (!KillerState.isDiscordInstalled(this@MainActivity)) {
                    Toast.makeText(this@MainActivity, "Discord не установлен на устройстве", Toast.LENGTH_LONG).show()
                    KillerState.appendLog(this@MainActivity, "Тест отменён: Discord (com.discord) не установлен")
                    refreshUi()
                    return@setOnClickListener
                }
                if (KillerState.isOneShotTestScheduled()) {
                    KillerState.cancelOneShotTest(this@MainActivity)
                    Toast.makeText(this@MainActivity, "Тест отменён", Toast.LENGTH_SHORT).show()
                } else {
                    val started = KillerState.scheduleOneShotTest(this@MainActivity, 10)
                    if (started) {
                        Toast.makeText(this@MainActivity, "Выключите экран! Старт через 10 с", Toast.LENGTH_LONG).show()
                    }
                }
                refreshUi()
            }
        })

        val logHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(12), 0, px(4))
        }
        logHeaderRow.addView(TextView(this).apply {
            text = "Последние события (до 30):"
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        logHeaderRow.addView(Button(this).apply {
            text = "Копировать лог"
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("DiscordKiller Log", KillerState.getLastLog(this@MainActivity)))
                Toast.makeText(this@MainActivity, "Лог скопирован", Toast.LENGTH_SHORT).show()
            }
        })
        root.addView(logHeaderRow)

        logText = TextView(this).apply {
            textSize = 12f
            gravity = Gravity.START
            setBackgroundColor(Color.parseColor("#1A888888"))
            setPadding(px(12), px(10), px(12), px(10))
        }
        root.addView(logText)

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun refreshUi() {
        discordMissingBanner.visibility =
            if (KillerState.isDiscordInstalled(this)) View.GONE else View.VISIBLE

        val paused = KillerState.getAutoUnlockPausedReason(this)
        if (paused != null) {
            pausedBanner.visibility = View.VISIBLE
            pausedBanner.text = "ПАУЗА АВТОРАЗБЛОКИРОВКИ: $paused.\nСохраните верный PIN/пароль или переключите тумблер, чтобы снять паузу."
        } else {
            pausedBanner.visibility = View.GONE
        }

        val accOn = KillerState.isAccessibilityEnabled(this)
        val accBound = DiscordForceStopService.instance != null
        accStatusText.text = "Accessibility: галочка=${if (accOn) "ВКЛ" else "ВЫКЛ"} | служба=${if (accBound) "ПОДКЛЮЧЕНА" else "НЕ ПОДКЛЮЧЕНА"}"
        accStatusText.setTextColor(
            when {
                accOn && accBound -> Color.parseColor("#2E7D32")
                accOn && !accBound -> Color.parseColor("#E65100")
                else -> Color.parseColor("#C62828")
            }
        )

        val nlOn = KillerState.isNotificationListenerEnabled(this)
        val nlBound = DiscordNotificationKillerService.isConnected()
        notifStatusText.text = "NotificationListener: галочка=${if (nlOn) "ВКЛ" else "ВЫКЛ"} | служба=${if (nlBound) "ПОДКЛЮЧЕНА" else "НЕ ПОДКЛЮЧЕНА"}"
        notifStatusText.setTextColor(
            when {
                nlOn && nlBound -> Color.parseColor("#2E7D32")
                nlOn && !nlBound -> Color.parseColor("#E65100")
                else -> Color.parseColor("#C62828")
            }
        )

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batOk = pm.isIgnoringBatteryOptimizations(packageName)
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val alarmOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) am.canScheduleExactAlarms() else true
        val overlayOk = Settings.canDrawOverlays(this)
        val notifPermOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
        sysPermsText.text =
            "Батарея (без огр.): ${if (batOk) "OK" else "НЕТ"}  |  Точные будильники: ${if (alarmOk) "OK" else "НЕТ"}\n" +
                "Поверх окон (BAL): ${if (overlayOk) "OK" else "НЕТ"}  |  Уведомления: ${if (notifPermOk) "OK" else "НЕТ"}"

        val hasCred = SecureCredentialStore.hasCredential(this)
        credStatusText.text = if (hasCred) {
            "PIN/пароль: СОХРАНЁН (зашифрован в Android Keystore)"
        } else {
            "PIN/пароль: не задан"
        }
        credStatusText.setTextColor(if (hasCred) Color.parseColor("#2E7D32") else Color.parseColor("#757575"))

        val tStr = KillerState.formatAlarmTime(this)
        alarmSwitch.text = "Встроенный таймер ОС ($tStr)"
        alarmTimeText.text = "Выбранное время: $tStr"

        logText.text = KillerState.getLastLog(this)
    }
}
