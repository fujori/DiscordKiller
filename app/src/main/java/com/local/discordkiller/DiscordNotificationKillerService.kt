package com.local.discordkiller

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService

class DiscordNotificationKillerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        if (instance === this) {
            instance = null
        }
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    fun tryDisconnectActiveCall(): String {
        val notifications = try {
            activeNotifications
        } catch (_: Exception) {
            return "ошибка чтения activeNotifications"
        } ?: return "activeNotifications == null"

        val stopWords = arrayOf(
            "звук", "микроф", "микр", "динамик", "громк", "видео", "камер",
            "mute", "unmute", "deafen", "speaker", "video", "camera",
            "accept", "answer", "принят", "ответ"
        )
        val disconnectKeywords = arrayOf(
            "отключиться", "откл. от", "выйти", "выход", "завершить", "сбросить", "отклонить",
            "disconnect", "leave", "hang up", "end call", "decline"
        )

        var discordNotifsFound = 0
        val seenActionTitles = mutableListOf<String>()

        for (sbn in notifications) {
            if (sbn.packageName != "com.discord") continue
            discordNotifsFound++
            val actions = sbn.notification?.actions ?: continue
            for (action in actions) {
                val rawTitle = action.title?.toString()?.trim() ?: continue
                seenActionTitles.add(rawTitle)
                val lower = rawTitle.lowercase()
                if (stopWords.any { sw -> lower.contains(sw) }) {
                    continue
                }
                if (disconnectKeywords.any { kw -> lower.contains(kw) }) {
                    val pi: PendingIntent? = action.actionIntent
                    if (pi != null) {
                        try {
                            pi.send()
                            return "нажата кнопка сброса звонка «$rawTitle»"
                        } catch (e: Exception) {
                            return "ошибка отправки action «$rawTitle»: ${e.message}"
                        }
                    }
                }
            }
        }

        return if (discordNotifsFound == 0) {
            "активных уведомлений com.discord нет"
        } else {
            val titlesStr = if (seenActionTitles.isEmpty()) "нет кнопок" else seenActionTitles.joinToString(", ")
            "уведомления com.discord есть ($discordNotifsFound), но кнопка сброса не совпала (кнопки: $titlesStr)"
        }
    }

    companion object {
        @Volatile
        private var instance: DiscordNotificationKillerService? = null

        fun isConnected(): Boolean = instance != null

        fun tryDisconnectCall(context: Context): String {
            if (!KillerState.isNotificationListenerEnabled(context)) {
                return "Уровень 1 (уведомления): доступ ВЫКЛЮЧЕН"
            }
            val svc = instance
            if (svc == null) {
                try {
                    requestRebind(ComponentName(context, DiscordNotificationKillerService::class.java))
                } catch (_: Exception) {
                }
                return "Уровень 1 (уведомления): служба не подключена (вызван requestRebind)"
            }
            return "Уровень 1 (уведомления): ${svc.tryDisconnectActiveCall()}"
        }
    }
}
