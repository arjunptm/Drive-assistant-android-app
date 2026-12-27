package com.mapsbledisplay

import android.app.Notification
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

/** A fixed set of inert navigation fields. Never walk extras or serialize actions or intents. */
internal object ControlledFields {
    private val navAction = Regex("""^(?:exit navigation|stop navigation|end navigation|navigation beenden)$""", RegexOption.IGNORE_CASE)
    fun hasExit(n: Notification) = try {
        n.actions?.take(12)?.any { navAction.matches(it.title?.toString()?.trim().orEmpty()) } == true
    } catch (_: RuntimeException) { false }

    @Suppress("DEPRECATION")
    fun read(n: Notification, row: JSONObject): JSONObject {
        val fields = JSONObject()
        val types = JSONObject()
        row.put("types", types)
        var truncated = false
        fun text(value: CharSequence): String {
            if (value.length > 8192) truncated = true
            val bounded = value.take(8192).toString()
            if (RouteLanguage.sensitive(bounded)) {
                row.put("redacted",true)
                return "[redacted]"
            }
            return bounded
        }
        fun copy(name: String, key: String) {
            try {
                if (!n.extras.containsKey(key)) return
                val v = n.extras.get(key)
                val kind = when {
                    v == null -> "null"
                    name == "lines" && v is Array<*> -> {
                        if (v.size > 32) truncated = true
                        fields.put(name, JSONArray().apply {
                            v.take(32).forEach { put(if (it is CharSequence) text(it) else JSONObject.NULL) }
                        })
                        "array"
                    }
                    name == "progress" || name == "max" || name == "indeterminate" -> when (v) {
                        is Int, is Boolean -> { fields.put(name,v); if (v is Int) "int" else "boolean" }
                        else -> "invalid"
                    }
                    v is CharSequence -> {
                        fields.put(name, text(v))
                        if (v is String) "string" else "styled"
                    }
                    else -> "other"
                }
                types.put(name, kind)
            } catch (_: Exception) { types.put(name, "error") }
        }
        copy("title", Notification.EXTRA_TITLE)
        copy("text", Notification.EXTRA_TEXT)
        copy("bigTitle", Notification.EXTRA_TITLE_BIG)
        copy("bigText", Notification.EXTRA_BIG_TEXT)
        copy("sub", Notification.EXTRA_SUB_TEXT)
        copy("summary", Notification.EXTRA_SUMMARY_TEXT)
        copy("info", Notification.EXTRA_INFO_TEXT)
        copy("lines", Notification.EXTRA_TEXT_LINES)
        copy("template", Notification.EXTRA_TEMPLATE)
        copy("progress", Notification.EXTRA_PROGRESS)
        copy("max", Notification.EXTRA_PROGRESS_MAX)
        copy("indeterminate", Notification.EXTRA_PROGRESS_INDETERMINATE)
        if (Build.VERSION.SDK_INT >= 31) copy("pictureDescription", Notification.EXTRA_PICTURE_CONTENT_DESCRIPTION)
        row.put("flags", n.flags).put("collapsed", n.contentView != null).put("expanded", n.bigContentView != null)
            .put("headsUp", n.headsUpContentView != null)
        val actions = JSONArray()
        for (a in n.actions.orEmpty().take(12)) {
            val label = a.title?.toString()?.trim() ?: continue
            if (navAction.matches(label) || label.lowercase() in setOf("mute","unmute","resume navigation",
                    "pause navigation","stop","resume","overview","add stop","report","next step")) actions.put(label)
        }
        row.put("actions", actions)
        if (truncated) row.put("truncated",true)
        return fields
    }
}
