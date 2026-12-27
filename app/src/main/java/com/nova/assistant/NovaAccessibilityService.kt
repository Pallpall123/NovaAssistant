package com.nova.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityEvent
import android.content.Intent
import android.provider.Settings
import android.os.Handler
import android.os.Looper

class NovaAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile private var instance: NovaAccessibilityService? = null

        fun isEnabledAndConnected(): Boolean = instance != null

        fun clickText(label: String): Boolean =
            instance?.clickTextInternal(label) ?: false

        fun typeText(value: String): Boolean =
            instance?.typeTextInternal(value) ?: false

        fun goBack(): Boolean =
            instance?.performGlobalAction(GLOBAL_ACTION_BACK) ?: false

        fun goHome(): Boolean =
            instance?.performGlobalAction(GLOBAL_ACTION_HOME) ?: false

        fun scrollDown(): Boolean =
            instance?.scrollInternal(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) ?: false

        fun scrollUp(): Boolean =
            instance?.scrollInternal(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) ?: false
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun allNodes(): List<AccessibilityNodeInfo> {
        val root = rootInActiveWindow ?: return emptyList()
        val result = mutableListOf<AccessibilityNodeInfo>()
        fun walk(node: AccessibilityNodeInfo) {
            result.add(node)
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { walk(it) }
            }
        }
        walk(root)
        return result
    }

    private fun clickTextInternal(label: String): Boolean {
        val target = label.trim()
        if (target.isEmpty()) return false
        val nodes = allNodes()
        val match = nodes.firstOrNull {
            val text = it.text?.toString().orEmpty()
            val desc = it.contentDescription?.toString().orEmpty()
            it.isVisibleToUser && (text.equals(target, true) ||
                desc.equals(target, true) ||
                text.contains(target, true) || desc.contains(target, true))
        } ?: return false

        var node: AccessibilityNodeInfo? = match
        while (node != null) {
            if (node.isClickable && node.isEnabled) {
                return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            node = node.parent
        }
        return match.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun typeTextInternal(value: String): Boolean {
        val node = allNodes().firstOrNull {
            it.isVisibleToUser && it.isEditable && it.isFocused
        } ?: allNodes().firstOrNull {
            it.isVisibleToUser && it.isEditable
        } ?: return false

        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                value
            )
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun scrollInternal(action: Int): Boolean {
        val nodes = allNodes()
        val target = nodes.lastOrNull {
            it.isVisibleToUser && it.isScrollable
        } ?: return false
        return target.performAction(action)
    }
}
