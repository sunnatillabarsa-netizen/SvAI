package com.sv.edgeai

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class ScreenControlService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: ScreenControlService? = null
            private set

        fun isConnected(): Boolean = instance != null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    fun dumpUiElements(): String {
        val root = rootInActiveWindow ?: return ""
        val dm = resources.displayMetrics
        val w = dm.widthPixels.coerceAtLeast(1)
        val h = dm.heightPixels.coerceAtLeast(1)
        val lines = mutableListOf<String>()
        val rect = Rect()

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || lines.size >= 55 || depth > 14) return
            if (node.packageName?.toString() == packageName) return

            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val label = if (text.isNotEmpty()) text else desc

            if (node.isVisibleToUser && (label.isNotEmpty() || node.isEditable)) {
                node.getBoundsInScreen(rect)
                if (rect.width() > 8 && rect.height() > 8 && rect.left < w && rect.top < h && rect.right > 0 && rect.bottom > 0) {
                    val cx = (((rect.left + rect.right) / 2f) / w * 1000f).toInt().coerceIn(0, 1000)
                    val cy = (((rect.top + rect.bottom) / 2f) / h * 1000f).toInt().coerceIn(0, 1000)
                    val tags = buildString {
                        if (node.isClickable) append("click ")
                        if (node.isEditable) append("input ")
                        if (node.isScrollable) append("scroll ")
                    }.trim()
                    lines.add("($cx,$cy) [$tags] "${label.replace("
", " ").take(40)}"")
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }

        walk(root, 0)
        return lines.joinToString("
")
    }

    fun openAppByName(query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return false
        return try {
            val pm = packageManager
            val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            val match = apps.firstOrNull {
                val label = it.loadLabel(pm).toString().lowercase()
                label == q || label.contains(q) || it.activityInfo.packageName.lowercase().contains(q)
            } ?: return false
            val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return false
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launch)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun clickByText(query: String): Boolean {
        val root = rootInActiveWindow ?: return false
        if (query.isBlank()) return false
        for (node in root.findAccessibilityNodeInfosByText(query)) {
            var cur: AccessibilityNodeInfo? = node
            var hops = 0
            while (cur != null && hops < 5) {
                if (cur.isClickable && cur.isVisibleToUser && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
                cur = cur.parent
                hops++
            }
        }
        return false
    }

    fun captureScreen(callback: (Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            callback(null)
            return
        }
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    try {
                        val hwBuffer = screenshot.hardwareBuffer
                        val hwBitmap = Bitmap.wrapHardwareBuffer(hwBuffer, screenshot.colorSpace)
                        val copy = hwBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                        hwBuffer.close()
                        callback(copy)
                    } catch (_: Exception) {
                        callback(null)
                    }
                }
                override fun onFailure(errorCode: Int) = callback(null)
            })
        } catch (_: Exception) {
            callback(null)
        }
    }

    fun tap(x: Float, y: Float, durationMs: Long = 60L) {
        val path = Path().apply { moveTo(x, y) }
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs)).build(), null, null)
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 260L) {
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(80L, 1200L))).build(), null, null)
    }

    fun inputText(text: String): Boolean {
        val focused = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun pressBack() { performGlobalAction(GLOBAL_ACTION_BACK) }
    fun pressHome() { performGlobalAction(GLOBAL_ACTION_HOME) }
    fun pressRecents() { performGlobalAction(GLOBAL_ACTION_RECENTS) }
}
