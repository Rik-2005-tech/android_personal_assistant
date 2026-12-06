package com.assistant.personal

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import java.io.FileOutputStream

class AssistantAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: AssistantAccessibilityService? = null
            private set

        @Volatile
        var latestPackageName: String = ""
            private set

        @Volatile
        var latestScreenText: String = ""
            private set

        fun isEnabled(): Boolean = instance != null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg.isNotBlank() && pkg != packageName) {
            val captured = extractCleanLines(root, 2500)
            if (captured.isNotBlank()) {
                latestPackageName = pkg
                latestScreenText = captured
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    fun captureCurrentScreen(limit: Int = 2500): Pair<String, String> {
        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString().orEmpty()
        if (root != null && pkg.isNotBlank() && pkg != packageName) {
            val text = extractCleanLines(root, limit)
            if (text.isNotBlank()) {
                latestPackageName = pkg
                latestScreenText = text
            }
        }
        return latestPackageName to latestScreenText.ifBlank {
            "Screen captured. Ask any question below."
        }
    }

    fun captureScreenBitmapAndText(
        onDone: (appPkg: String, screenText: String, tempImagePath: String?) -> Unit
    ) {
        val (pkg, text) = captureCurrentScreen()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            onDone(pkg, text, null)
            return
        }
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val path = runCatching {
                            val hb = screenshot.hardwareBuffer
                            val hwBmp = Bitmap.wrapHardwareBuffer(hb, screenshot.colorSpace)
                            val softBmp = hwBmp?.copy(Bitmap.Config.ARGB_8888, false)
                            hwBmp?.recycle()
                            hb.close()
                            if (softBmp == null) return@runCatching null

                            val maxDim = 1080
                            val scaled = if (softBmp.width > maxDim || softBmp.height > maxDim) {
                                val ratio = maxDim.toFloat() / maxOf(softBmp.width, softBmp.height)
                                Bitmap.createScaledBitmap(
                                    softBmp,
                                    (softBmp.width * ratio).toInt(),
                                    (softBmp.height * ratio).toInt(),
                                    true
                                ).also { if (it != softBmp) softBmp.recycle() }
                            } else softBmp

                            val tempFile = File(cacheDir, "temp_screen.jpg")
                            FileOutputStream(tempFile).use { out ->
                                scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
                            }
                            scaled.recycle()
                            tempFile.absolutePath
                        }.getOrNull()
                        onDone(pkg, text, path)
                    }

                    override fun onFailure(errorCode: Int) {
                        onDone(pkg, text, null)
                    }
                }
            )
        } catch (_: Exception) {
            onDone(pkg, text, null)
        }
    }

    fun tapByText(targetText: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val nodes = root.findAccessibilityNodeInfosByText(targetText) ?: return false
        for (node in nodes) {
            var clickable: AccessibilityNodeInfo? = node
            while (clickable != null && !clickable.isClickable) {
                clickable = clickable.parent
            }
            if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
        }
        return false
    }

    fun scrollForward(): Boolean {
        val root = rootInActiveWindow ?: return false
        return findScrollable(root)?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) ?: false
    }

    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    fun readVisibleScreenText(limit: Int = 1500): String {
        val (_, text) = captureCurrentScreen(limit)
        return text
    }

    private fun findScrollable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isScrollable) return node
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { child ->
                findScrollable(child)?.let { return it }
            }
        }
        return null
    }

    private fun extractCleanLines(root: AccessibilityNodeInfo, limit: Int): String {
        val seen = LinkedHashSet<String>()
        var totalLen = 0
        fun walk(node: AccessibilityNodeInfo) {
            if (totalLen >= limit) return
            val t = node.text?.toString()?.trim()?.replace(Regex("\\s+"), " ")
            if (!t.isNullOrBlank() && seen.add(t)) {
                totalLen += t.length + 1
            } else {
                val desc = node.contentDescription?.toString()?.trim()?.replace(Regex("\\s+"), " ")
                if (!desc.isNullOrBlank() && seen.add(desc)) {
                    totalLen += desc.length + 1
                }
            }
            for (i in 0 until node.childCount) {
                if (totalLen >= limit) break
                node.getChild(i)?.let { walk(it) }
            }
        }
        walk(root)
        return seen.joinToString("\n").take(limit)
    }
}
