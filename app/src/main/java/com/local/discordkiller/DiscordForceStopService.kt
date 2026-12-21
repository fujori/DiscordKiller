package com.local.discordkiller

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.content.ContextCompat

class DiscordForceStopService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var unlockReceiverRegistered = false

    private var safetyTimeoutRunnable: Runnable? = null
    private var pollUnlockRunnable: Runnable? = null
    private var settingsPollRunnable: Runnable? = null
    private var confirmRetryDone = false

    @Volatile
    private var confirmInProgress = false

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            if (intent?.action == Intent.ACTION_USER_PRESENT && KillerState.isPendingUnlockValid(context)) {
                handler.postDelayed({
                    if (KillerState.isPendingUnlockValid(context)) {
                        KillerState.openDiscordSettingsArmed(
                            context,
                            "После разблокировки",
                            relockAfter = false
                        )
                    }
                }, 250L)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        KillerState.initCache(this)
        if (!unlockReceiverRegistered) {
            ContextCompat.registerReceiver(
                this,
                unlockReceiver,
                IntentFilter(Intent.ACTION_USER_PRESENT),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            unlockReceiverRegistered = true
        }
    }

    override fun onDestroy() {
        cancelSafetyRunnables()
        if (instance === this) {
            instance = null
        }
        if (unlockReceiverRegistered) {
            try {
                unregisterReceiver(unlockReceiver)
            } catch (_: Exception) {
            }
            unlockReceiverRegistered = false
        }
        super.onDestroy()
    }

    fun lockScreenNow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        }
    }

    private fun cancelSafetyRunnables() {
        safetyTimeoutRunnable?.let { handler.removeCallbacks(it) }
        safetyTimeoutRunnable = null
        pollUnlockRunnable?.let { handler.removeCallbacks(it) }
        pollUnlockRunnable = null
        settingsPollRunnable?.let { handler.removeCallbacks(it) }
        settingsPollRunnable = null
    }

    fun startSettingsPolling() {
        settingsPollRunnable?.let { handler.removeCallbacks(it) }
        confirmRetryDone = false
        confirmInProgress = false
        val ticker = object : Runnable {
            override fun run() {
                if (System.currentTimeMillis() > KillerState.armedUntilMsCache) return
                if (KillerState.isUnlockModeActive(this@DiscordForceStopService)) return
                processSettingsStep()
                if (System.currentTimeMillis() <= KillerState.armedUntilMsCache) {
                    handler.postDelayed(this, 350L)
                }
            }
        }
        settingsPollRunnable = ticker
        handler.postDelayed(ticker, 350L)
    }

    fun startAutoUnlockAndKill(sourceTag: String) {
        cancelSafetyRunnables()
        confirmRetryDone = false
        confirmInProgress = false

        val safety = Runnable {
            val shouldRelock = KillerState.wasLockedBeforeKill(this)
            KillerState.appendLog(this, "Таймаут операции — сбрасываю состояние")
            KillerState.resetArm(this)
            if (shouldRelock) {
                lockScreenNow()
            }
        }
        safetyTimeoutRunnable = safety
        handler.postDelayed(safety, 32_000L)

        // Step A: Wake display & natively request keyguard bouncer via KillDiscordActivity
        KillerState.launchWakeHelper(this, requestDismissKeyguard = true)

        // Wait 700ms for screen wake; if bouncer is not open yet, perform fallback upward swipe (Samsung Galaxy One UI)
        handler.postDelayed({
            if (!KillerState.isUnlockModeActive(this)) return@postDelayed
            if (!KillerState.isKeyguardLocked(this)) {
                proceedAfterUnlocked(sourceTag)
                return@postDelayed
            }
            if (isCredentialUiVisible()) {
                attemptEnterCredential(sourceTag, attempt = 0)
            } else {
                dispatchSwipeUp {
                    handler.postDelayed({
                        attemptEnterCredential(sourceTag, attempt = 0)
                    }, 550L)
                }
            }
        }, 700L)
    }

    private fun dispatchSwipeUp(onDone: () -> Unit) {
        val dm = resources.displayMetrics
        if (dm.widthPixels <= 0 || dm.heightPixels <= 0) {
            onDone()
            return
        }
        val cx = dm.widthPixels * 0.5f
        // Relative coordinates (0.68 -> 0.20) work across Samsung Galaxy S/A/M/Z/Tab aspect ratios and stay above under-display fingerprint zones
        val startY = dm.heightPixels * 0.68f
        val endY = dm.heightPixels * 0.20f

        val path = Path().apply {
            moveTo(cx, startY)
            lineTo(cx, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 280L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                onDone()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                onDone()
            }
        }, handler)
        if (!dispatched) {
            onDone()
        }
    }

    private fun tapBoundsCenter(rect: Rect, onDone: (() -> Unit)? = null) {
        if (rect.isEmpty) {
            onDone?.invoke()
            return
        }
        val path = Path().apply {
            moveTo(rect.exactCenterX(), rect.exactCenterY())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 45L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val ok = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                onDone?.invoke()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                onDone?.invoke()
            }
        }, handler)
        if (!ok) {
            onDone?.invoke()
        }
    }

    private fun isPinKeypadPresent(roots: List<AccessibilityNodeInfo>): Boolean {
        val foundDigits = mutableSetOf<Char>()
        for (d in '0'..'9') {
            if (findDigitKeyNodeInRoots(roots, d) != null) {
                foundDigits.add(d)
                if (foundDigits.size >= 3) return true
            }
        }
        return false
    }

    private fun isCredentialUiVisible(): Boolean {
        val roots = getSystemUiRoots()
        if (roots.isEmpty()) return false
        if (isPinKeypadPresent(roots)) return true
        return findPasswordEditTextInRoots(roots) != null
    }

    private fun attemptEnterCredential(sourceTag: String, attempt: Int) {
        if (!KillerState.isUnlockModeActive(this)) return
        if (!KillerState.isKeyguardLocked(this)) {
            proceedAfterUnlocked(sourceTag)
            return
        }

        val secret = SecureCredentialStore.loadCredential(this)
        if (secret.isNullOrEmpty()) {
            finishUnlockFailure("PIN/пароль не найден в Keystore", pauseAutoUnlock = false)
            return
        }

        val sysRoots = getSystemUiRoots()
        if (sysRoots.isNotEmpty()) {
            // 1) Numeric PIN keypad: require >= 3 distinct visible digit keys
            val isAllDigits = secret.all { it in '0'..'9' }
            if (isAllDigits && isPinKeypadPresent(sysRoots)) {
                enterPinDigits(secret, index = 0, sourceTag = sourceTag)
                return
            }

            // 2) Alphanumeric password EditText
            val pwdField = findPasswordEditTextInRoots(sysRoots)
            if (pwdField != null) {
                pwdField.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, secret)
                }
                pwdField.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                handler.postDelayed({
                    if (!KillerState.isUnlockModeActive(this)) return@postDelayed
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        pwdField.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                    }
                    handler.postDelayed({
                        if (KillerState.isKeyguardLocked(this)) {
                            clickConfirmKeyInRoots(getSystemUiAndImeRoots())
                        }
                        waitForUnlock(sourceTag, startMs = System.currentTimeMillis())
                    }, 250L)
                }, 220L)
                return
            }
        }

        // Extra retries accommodate slower Samsung Galaxy A/M/Tab models rendering One UI bouncer
        if (attempt < 8) {
            handler.postDelayed({
                if ((attempt == 2 || attempt == 5) && KillerState.isKeyguardLocked(this)) {
                    dispatchSwipeUp {
                        handler.postDelayed({
                            attemptEnterCredential(sourceTag, attempt + 1)
                        }, 500L)
                    }
                } else {
                    attemptEnterCredential(sourceTag, attempt + 1)
                }
            }, 500L)
        } else {
            finishUnlockFailure("Не найдена клавиатура PIN / поле пароля", pauseAutoUnlock = false)
        }
    }

    private fun enterPinDigits(pin: String, index: Int, sourceTag: String) {
        if (!KillerState.isUnlockModeActive(this)) return
        if (!KillerState.isKeyguardLocked(this)) {
            proceedAfterUnlocked(sourceTag)
            return
        }

        if (index >= pin.length) {
            handler.postDelayed({
                if (!KillerState.isUnlockModeActive(this)) return@postDelayed
                if (KillerState.isKeyguardLocked(this)) {
                    clickConfirmKeyInRoots(getSystemUiAndImeRoots())
                }
                waitForUnlock(sourceTag, startMs = System.currentTimeMillis())
            }, 350L)
            return
        }

        val ch = pin[index]
        val roots = getSystemUiRoots()
        val keyNode = findDigitKeyNodeInRoots(roots, ch)
        if (keyNode == null) {
            // NEVER skip a digit!
            finishUnlockFailure("Не найдена кнопка цифры на экране PIN — ввод прерван", pauseAutoUnlock = false)
            return
        }

        val clickable = findClickableSelfOrParent(keyNode)
        val clicked = clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        if (clicked) {
            handler.postDelayed({
                enterPinDigits(pin, index + 1, sourceTag)
            }, 220L)
        } else {
            val rect = Rect()
            keyNode.getBoundsInScreen(rect)
            tapBoundsCenter(rect) {
                handler.postDelayed({
                    enterPinDigits(pin, index + 1, sourceTag)
                }, 150L)
            }
        }
    }

    private fun waitForUnlock(sourceTag: String, startMs: Long) {
        pollUnlockRunnable?.let { handler.removeCallbacks(it) }
        val r = object : Runnable {
            override fun run() {
                if (!KillerState.isUnlockModeActive(this@DiscordForceStopService)) return
                val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                if (!km.isKeyguardLocked) {
                    proceedAfterUnlocked(sourceTag)
                    return
                }
                // Strict single-attempt fuse: 5s timeout -> pause auto-unlock!
                if (System.currentTimeMillis() - startMs >= 5_000L) {
                    finishUnlockFailure(
                        "Не удалось разблокировать экран за 5 с — авторазблокировка поставлена на паузу",
                        pauseAutoUnlock = true
                    )
                    return
                }
                handler.postDelayed(this, 250L)
            }
        }
        pollUnlockRunnable = r
        handler.post(r)
    }

    private fun proceedAfterUnlocked(sourceTag: String) {
        pollUnlockRunnable?.let { handler.removeCallbacks(it) }
        pollUnlockRunnable = null
        KillerState.appendLog(this, "Экран разблокирован — останавливаю Discord")
        KillerState.openDiscordSettingsArmed(
            this,
            "$sourceTag → авторазблокирован",
            relockAfter = KillerState.wasLockedBeforeKill(this)
        )
    }

    private fun finishUnlockFailure(reason: String, pauseAutoUnlock: Boolean) {
        val shouldRelock = KillerState.wasLockedBeforeKill(this)
        cancelSafetyRunnables()
        KillerState.appendLog(this, "Уровень 2: $reason")
        if (pauseAutoUnlock) {
            KillerState.setAutoUnlockPaused(this, reason)
            KillerState.postErrorNotification(this, "DiscordKiller: пауза авторазблокировки", reason)
        } else {
            KillerState.postErrorNotification(this, "DiscordKiller: сбой", reason)
        }
        KillerState.resetArm(this)
        if (shouldRelock) {
            lockScreenNow()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Strict 0% overhead sleep check using in-memory volatile cache (no SharedPreferences reads!)
        if (System.currentTimeMillis() > KillerState.armedUntilMsCache) {
            return
        }
        if (KillerState.isUnlockModeActive(this)) {
            return
        }
        processSettingsStep()
    }

    private fun processSettingsStep() {
        val roots = getSettingsAndDialogRoots()
        if (roots.isEmpty()) return
        val step = KillerState.getStep(this)

        if (step == 0) {
            // Safety guard: verify Discord App Info screen is actually open before clicking Stop
            val hasDiscordHeader = roots.any { r -> containsDiscordIdentity(r) }
            if (!hasDiscordHeader) return

            val stopNode = findSafeForceStopButton(roots) ?: return
            val target = findClickableSelfOrParent(stopNode)
            val isEnabled = stopNode.isEnabled && (target?.isEnabled ?: false)

            if (!isEnabled) {
                finishStopAndMaybeRelock("Discord уже был остановлен")
                return
            }

            val clicked = target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            if (clicked) {
                KillerState.setStep(this, 1)
            }
        } else if (step == 1 && !confirmInProgress) {
            val confirmNode = findConfirmDialogButton(roots) ?: return
            val target = findClickableSelfOrParent(confirmNode) ?: confirmNode
            if (!target.isEnabled) return

            confirmInProgress = true
            val clicked = target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (clicked) {
                // Verify after 350ms that dialog closed / Stop became disabled (retry OK once if needed)
                handler.postDelayed({
                    if (System.currentTimeMillis() > KillerState.armedUntilMsCache) {
                        confirmInProgress = false
                        return@postDelayed
                    }
                    val checkRoots = getSettingsAndDialogRoots()
                    val stillConfirm = findConfirmDialogButton(checkRoots)
                    if (stillConfirm != null && !confirmRetryDone) {
                        confirmRetryDone = true
                        findClickableSelfOrParent(stillConfirm)
                            ?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        handler.postDelayed({
                            finishStopAndMaybeRelock("Discord принудительно остановлен (повторный ОК)")
                        }, 300L)
                    } else {
                        finishStopAndMaybeRelock("Discord принудительно остановлен")
                    }
                }, 350L)
            } else {
                confirmInProgress = false
            }
        }
    }

    private fun finishStopAndMaybeRelock(logMessage: String) {
        if (KillerState.armedUntilMsCache == 0L) return
        val shouldRelock = KillerState.wasLockedBeforeKill(this)
        confirmInProgress = false
        cancelSafetyRunnables()
        KillerState.resetArm(this)
        KillerState.appendLog(this, logMessage)

        handler.postDelayed({
            performGlobalAction(GLOBAL_ACTION_HOME)
            if (shouldRelock) {
                handler.postDelayed({
                    lockScreenNow()
                }, 300L)
            }
        }, 300L)
    }

    override fun onInterrupt() {
        // Nothing to clean up
    }

    private fun getSystemUiRoots(): List<AccessibilityNodeInfo> {
        val result = mutableListOf<AccessibilityNodeInfo>()
        val active = rootInActiveWindow
        if (active?.packageName?.toString() == "com.android.systemui") {
            result.add(active)
        }
        windows?.forEach { w ->
            val r = w.root ?: return@forEach
            if (r.packageName?.toString() == "com.android.systemui" && result.none { it == r }) {
                result.add(r)
            }
        }
        return result
    }

    private fun getSystemUiAndImeRoots(): List<AccessibilityNodeInfo> {
        val result = getSystemUiRoots().toMutableList()
        windows?.forEach { w ->
            if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                val r = w.root ?: return@forEach
                if (result.none { it == r }) result.add(r)
            }
        }
        return result
    }

    private fun getSettingsAndDialogRoots(): List<AccessibilityNodeInfo> {
        val allowed = setOf("com.android.settings", "com.samsung.android.settings", "android")
        val result = mutableListOf<AccessibilityNodeInfo>()
        val active = rootInActiveWindow
        if (active != null && active.packageName?.toString() in allowed) {
            result.add(active)
        }
        windows?.forEach { w ->
            val r = w.root ?: return@forEach
            if (r.packageName?.toString() in allowed && result.none { it == r }) {
                result.add(r)
            }
        }
        return result
    }

    private fun containsDiscordIdentity(root: AccessibilityNodeInfo): Boolean {
        val nodes = root.findAccessibilityNodeInfosByText("Discord")
        if (!nodes.isNullOrEmpty()) return true
        val pkgNodes = root.findAccessibilityNodeInfosByText(KillerState.DISCORD_PACKAGE)
        return !pkgNodes.isNullOrEmpty()
    }

    private fun findDigitKeyNodeInRoots(roots: List<AccessibilityNodeInfo>, digit: Char): AccessibilityNodeInfo? {
        val dStr = digit.toString()
        val idCandidates = arrayOf(
            "com.android.systemui:id/key$digit",
            "com.android.systemui:id/sec_key_$digit"
        )
        for (root in roots) {
            for (id in idCandidates) {
                val found = root.findAccessibilityNodeInfosByViewId(id)
                val visible = found?.firstOrNull { it.isVisibleToUser }
                if (visible != null) return visible
            }
        }
        for (root in roots) {
            val stack = ArrayDeque<AccessibilityNodeInfo>()
            stack.add(root)
            while (stack.isNotEmpty()) {
                val n = stack.removeFirst()
                if (n.isVisibleToUser) {
                    val vid = n.viewIdResourceName ?: ""
                    val txt = n.text?.toString()?.trim() ?: ""
                    val desc = n.contentDescription?.toString()?.trim() ?: ""
                    val matchesDigit = vid.endsWith(":id/key$digit") ||
                        vid.endsWith(":id/sec_key_$digit") ||
                        ((txt == dStr || desc == dStr) && (n.isClickable || (n.parent?.isClickable == true)))
                    if (matchesDigit) return n
                }
                for (i in 0 until n.childCount) {
                    n.getChild(i)?.let { stack.add(it) }
                }
            }
        }
        return null
    }

    private fun findPasswordEditTextInRoots(roots: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        for (root in roots) {
            val byId = root.findAccessibilityNodeInfosByViewId("com.android.systemui:id/passwordEntry")
            val vis = byId?.firstOrNull { it.isVisibleToUser }
            if (vis != null) return vis
        }
        for (root in roots) {
            val stack = ArrayDeque<AccessibilityNodeInfo>()
            stack.add(root)
            while (stack.isNotEmpty()) {
                val n = stack.removeFirst()
                if (n.isVisibleToUser) {
                    val cls = n.className?.toString() ?: ""
                    if (cls.contains("EditText", ignoreCase = true) && (n.isEditable || n.isPassword)) {
                        return n
                    }
                }
                for (i in 0 until n.childCount) {
                    n.getChild(i)?.let { stack.add(it) }
                }
            }
        }
        return null
    }

    private fun clickConfirmKeyInRoots(roots: List<AccessibilityNodeInfo>): Boolean {
        val confirmLabels = arrayOf("ОК", "OK", "Готово", "Done", "Ввод", "Enter")
        val candidates = ArrayList<AccessibilityNodeInfo>()

        for (root in roots) {
            val byId = root.findAccessibilityNodeInfosByViewId("com.android.systemui:id/key_enter")
            if (!byId.isNullOrEmpty()) candidates.addAll(byId.filter { it.isVisibleToUser })
        }
        for (root in roots) {
            val stack = ArrayDeque<AccessibilityNodeInfo>()
            stack.add(root)
            while (stack.isNotEmpty()) {
                val n = stack.removeFirst()
                if (n.isVisibleToUser) {
                    val vid = n.viewIdResourceName ?: ""
                    val txt = n.text?.toString()?.trim() ?: ""
                    val desc = n.contentDescription?.toString()?.trim() ?: ""
                    if (vid.endsWith(":id/key_enter") ||
                        confirmLabels.any { lbl -> txt.equals(lbl, true) || desc.equals(lbl, true) }
                    ) {
                        candidates.add(n)
                    }
                }
                for (i in 0 until n.childCount) {
                    n.getChild(i)?.let { stack.add(it) }
                }
            }
        }

        for (node in candidates) {
            val clickable = findClickableSelfOrParent(node)
            if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (!rect.isEmpty) {
                tapBoundsCenter(rect)
                return true
            }
        }
        return false
    }

    // NEVER clicks button3 blindly — verifies label is explicitly Force Stop and NOT Uninstall/Disable
    private fun findSafeForceStopButton(roots: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        val allowTexts = arrayOf("принудительно остановить", "остановить", "force stop")
        val forbidTexts = arrayOf("удал", "uninstall", "откл", "disable")

        for (root in roots) {
            val stack = ArrayDeque<AccessibilityNodeInfo>()
            stack.add(root)
            while (stack.isNotEmpty()) {
                val n = stack.removeFirst()
                if (n.isVisibleToUser) {
                    val label = (n.text?.toString() ?: n.contentDescription?.toString() ?: "").trim()
                    if (label.length in 1..36) {
                        val lower = label.lowercase()
                        val isAllowed = allowTexts.any { lower == it || lower.contains(it) }
                        val isForbidden = forbidTexts.any { lower.contains(it) }
                        if (isAllowed && !isForbidden) {
                            return n
                        }
                    }
                }
                for (i in 0 until n.childCount) {
                    n.getChild(i)?.let { stack.add(it) }
                }
            }
        }
        return null
    }

    private fun findConfirmDialogButton(roots: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        val safeConfirmLabels = arrayOf("ок", "ok", "остановить", "force stop", "да", "yes")
        val forbidLabels = arrayOf("удал", "uninstall", "откл", "disable")

        for (root in roots) {
            val dialogButtons = root.findAccessibilityNodeInfosByViewId("android:id/button1")
            val vis = dialogButtons?.firstOrNull { btn ->
                if (!btn.isVisibleToUser) return@firstOrNull false
                val lbl = (btn.text?.toString() ?: btn.contentDescription?.toString() ?: "").trim().lowercase()
                lbl.isNotEmpty() &&
                    safeConfirmLabels.any { lbl == it || lbl.contains(it) } &&
                    forbidLabels.none { lbl.contains(it) }
            }
            if (vis != null) return vis
        }
        val texts = arrayOf("ОК", "OK", "Остановить", "Force stop")
        for (root in roots) {
            for (txt in texts) {
                val nodes = root.findAccessibilityNodeInfosByText(txt) ?: continue
                for (n in nodes) {
                    if (!n.isVisibleToUser) continue
                    val vid = n.viewIdResourceName ?: ""
                    if (vid == "com.android.settings:id/button3" || vid == "com.android.settings:id/force_stop_button") {
                        continue
                    }
                    val label = (n.text?.toString() ?: n.contentDescription?.toString() ?: "").trim()
                    if (label.equals(txt, ignoreCase = true) && n.isClickable) {
                        return n
                    }
                }
            }
        }
        return null
    }

    private fun findClickableSelfOrParent(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 4) {
            if (cur.isClickable) return cur
            cur = cur.parent
            depth++
        }
        return node
    }

    companion object {
        @Volatile
        var instance: DiscordForceStopService? = null
    }
}
