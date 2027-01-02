package com.manhwatranslate.jcc

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.graphics.Path
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent

/**
 * Optional accessibility service used only for the explicit "auto roll / auto buy" switch. It
 * dispatches a single tap at coordinates detected by the assistant's OCR; it never reads window
 * content and does nothing unless the user has enabled both the assistant and the AUTO toggle.
 */
class JccAutomationService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    private fun tapInternal(x: Float, y: Float): Boolean {
        if (!x.isFinite() || !y.isFinite() || x <= 0f || y <= 0f) return false
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, TAP_MS))
            .build()
        return runCatching { dispatchGesture(gesture, null, null) }.getOrDefault(false)
    }

    companion object {
        private const val TAP_MS = 70L

        @Volatile
        private var instance: JccAutomationService? = null

        fun isConnected(): Boolean = instance != null

        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            val enabled = runCatching {
                Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            }.getOrNull().orEmpty()
            if (enabled.isBlank()) return false
            val expected = ComponentName(context.packageName, JccAutomationService::class.java.name)
            return enabled.split(':').any { raw ->
                val component = ComponentName.unflattenFromString(raw.trim()) ?: return@any false
                component.packageName == expected.packageName &&
                    (component.className == expected.className || component.className.endsWith(".JccAutomationService"))
            }
        }

        fun tap(x: Float, y: Float): Boolean = instance?.tapInternal(x, y) ?: false
    }
}
