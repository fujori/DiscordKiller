package com.local.discordkiller

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager

class KillAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val isOneShotTest = intent?.getBooleanExtra(EXTRA_ONE_SHOT_TEST, false) == true
        val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as PowerManager
        val partialWl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DiscordKiller:AlarmPartial")
        partialWl.setReferenceCounted(false)
        try {
            partialWl.acquire(10_000L)
        } catch (_: Exception) {
        }

        if (!isOneShotTest && KillerState.isAlarmEnabled(context)) {
            KillerState.scheduleNextAlarm(context)
        }

        val source = if (isOneShotTest) "Тест (10 с)" else "Таймер ${KillerState.formatAlarmTime(context)}"
        KillerState.triggerKill(context, source)
    }

    companion object {
        const val EXTRA_ONE_SHOT_TEST = "extra_one_shot_test"
    }
}
