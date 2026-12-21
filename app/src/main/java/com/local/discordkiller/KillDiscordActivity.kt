package com.local.discordkiller

import android.app.Activity
import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager

class KillDiscordActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private val finishRunnable = Runnable {
        if (!isFinishing && !isDestroyed) {
            finishAndRemoveTask()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )

        val wakeOnly = intent?.getBooleanExtra(EXTRA_WAKE_ONLY, false) == true
        val reqDismiss = intent?.getBooleanExtra(EXTRA_REQUEST_DISMISS_KEYGUARD, false) == true

        if (!wakeOnly) {
            KillerState.triggerKill(this, "Сценарий/Ярлык")
        }

        val km = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        if (reqDismiss && km.isKeyguardLocked) {
            try {
                km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        handler.removeCallbacks(finishRunnable)
                        if (!isFinishing && !isDestroyed) finishAndRemoveTask()
                    }
                })
            } catch (_: Exception) {
            }
        }

        // Keep window attached briefly so One UI wakes display and shows bouncer reliably
        handler.postDelayed(finishRunnable, 1_350L)
    }

    override fun onDestroy() {
        handler.removeCallbacks(finishRunnable)
        super.onDestroy()
    }

    companion object {
        const val EXTRA_WAKE_ONLY = "extra_wake_only"
        const val EXTRA_REQUEST_DISMISS_KEYGUARD = "extra_request_dismiss_keyguard"
    }
}
