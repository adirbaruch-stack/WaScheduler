package com.adir.wascheduler

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.net.Uri
import android.os.*
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/*
 * אם עדכון של ווטסאפ שובר את השליחה, מעדכנים כאן:
 * ENTRY_ID - מזהה תיבת ההקלדה
 * SEND_IDS - מזהי כפתור השליחה
 * SEND_WORDS - תיאור הכפתור לפי שפת המכשיר
 * מזהים חדשים מוצאים בעזרת:
 * adb shell uiautomator dump
 */
private const val WA = "com.whatsapp"
private const val ENTRY_ID = "$WA:id/entry"
private val SEND_IDS = listOf("$WA:id/send")
private val SEND_WORDS = listOf("שלח", "שליחה", "Send")
private const val TIMEOUT_MS = 25_000L

fun whatsappIntent(t: Task): Intent =
    (if (t.isPhone) Intent(Intent.ACTION_VIEW, Uri.parse(
        "https://api.whatsapp.com/send?phone=${t.recipient}&text=${Uri.encode(t.message)}"))
    else Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t.message))
        .setPackage(WA)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

private enum class Stage { IDLE, PICK_GROUP, CONFIRM_PICK, SEND }

class SendService : AccessibilityService() {
    companion object { @Volatile var instance: SendService? = null }

    private val handler = Handler(Looper.getMainLooper())
    private var stage = Stage.IDLE
    private var task: Task? = null
    private var deadline = 0L
    private var lastClick = 0L

    private val poll = object : Runnable {
        override fun run() {
            step()
            if (stage != Stage.IDLE) handler.postDelayed(this, 700)
        }
    }

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) { step() }
    override fun onInterrupt() {}
    override fun onDestroy() {
        instance = null
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    fun start(t: Task) {
        handler.post {
            if (task != null) { handler.postDelayed({ start(t) }, 10_000); return@post }
            task = t
            startActivity(Intent(this, SendActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            handler.postDelayed({
                if (task === t && stage == Stage.IDLE) fail("המסך נעול. לחץ ושלח ידנית")
            }, 30_000)
        }
    }

    fun openWhatsApp() {
        val t = task ?: return
        stage = if (t.isPhone) Stage.SEND else Stage.PICK_GROUP
        deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        lastClick = SystemClock.elapsedRealtime()
        try { startActivity(whatsappIntent(t)) } catch (e: Exception) { fail("ווטסאפ לא נמצא"); return }
        handler.post(poll)
    }

    private fun step() {
        val t = task ?: return
        if (stage == Stage.IDLE) return
        val now = SystemClock.elapsedRealtime()
        if (now > deadline) { fail("לא אושרה שליחה. בדוק בווטסאפ"); return }
        if (now - lastClick < 1200) return
        val root = rootInActiveWindow ?: return
        if (root.packageName != WA) return
        val entry = root.findAccessibilityNodeInfosByViewId(ENTRY_ID).firstOrNull()
        val textReady = entry?.text?.toString()?.trim() == t.message.trim()

        when (stage) {
            Stage.PICK_GROUP -> {
                val row = root.findAccessibilityNodeInfosByText(t.recipient)
                    .firstOrNull { it.text?.toString() == t.recipient }
                if (click(row)) stage = Stage.CONFIRM_PICK
            }
            Stage.CONFIRM_PICK -> {
                if (textReady) stage = Stage.SEND
                else if (entry == null && click(sendButton(root))) stage = Stage.SEND
            }
            Stage.SEND -> {
                if (textReady && click(sendButton(root))) finishSend()
            }
            Stage.IDLE -> {}
        }
    }

    private fun sendButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        SEND_IDS.forEach { id -> root.findAccessibilityNodeInfosByViewId(id).firstOrNull()?.let { return it } }
        return SEND_WORDS.flatMap { root.findAccessibilityNodeInfosByText(it) }.firstOrNull { n ->
            SEND_WORDS.any { w -> n.contentDescription?.toString() == w || n.text?.toString() == w }
        }
    }

    private fun click(node: AccessibilityNodeInfo?): Boolean {
        var n = node
        while (n != null && !n.isClickable) n = n.parent
        val ok = n?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        if (ok) lastClick = SystemClock.elapsedRealtime()
        return ok
    }

    private fun finishSend() {
        stage = Stage.IDLE
        handler.postDelayed({ performGlobalAction(GLOBAL_ACTION_HOME); task = null }, 2000)
    }

    private fun fail(reason: String) {
        task?.let { notify(this, it.id, reason, whatsappIntent(it)) }
        stage = Stage.IDLE
        task = null
    }
}

class SendActivity : Activity() {
    private var requested = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
    }

    override fun onResume() {
        super.onResume()
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked) go()
        else if (!requested) {
            requested = true
            km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() { go() }
                override fun onDismissCancelled() { finish() }
            })
        }
    }

    private fun go() {
        if (isFinishing) return
        SendService.instance?.openWhatsApp()
        finish()
    }
}
