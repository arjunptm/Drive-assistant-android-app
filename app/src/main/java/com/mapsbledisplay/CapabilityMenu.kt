package com.mapsbledisplay

import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class CapabilityMenu(private val activity: MainActivity) {
    private var pending: String? = null
    private val export = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val text = pending
        pending = null
        if (uri == null) return@registerForActivityResult
        activity.lifecycleScope.launch {
            val ok = text != null && uri.scheme == "content" &&
                uri.authority == "com.android.externalstorage.documents" && withContext(Dispatchers.IO) {
                try {
                    activity.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter()?.use {
                        it.write(text)
                        true
                    } ?: false
                } catch (_: Exception) { false }
            }
            Toast.makeText(activity, if (ok) "Private report saved" else "Export failed. Choose internal storage.",
                Toast.LENGTH_LONG).show()
        }
    }

    fun show() {
        val pad = (18 * activity.resources.displayMetrics.density).toInt()
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, 0, pad, pad)
        }
        fun line(size: Float) = TextView(activity).apply {
            textSize = size
            setPadding(0, pad / 2, 0, pad / 2)
            body.addView(this)
        }
        fun button() = Button(activity).apply {
            isAllCaps = false
            minHeight = 3 * pad
            body.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        val heading = line(20f)
        val toggle = button()
        val save = button().apply {
            setText(R.string.media_export)
            setOnClickListener {
                pending = MediaStudy.report ?: return@setOnClickListener
                export.launch("media-study.txt")
            }
        }
        val summary = line(16f)
        line(14f).setText(R.string.media_study_notice)
        fun refresh() {
            val active = MediaStudy.active
            val ready = MapsNotificationListenerService.mediaAllowed
            heading.setText(when {
                active -> R.string.media_recording
                ready -> R.string.media_off
                else -> R.string.media_no_listener
            })
            toggle.setText(if (active) R.string.media_stop else R.string.media_start)
            toggle.isEnabled = active || ready
            save.isEnabled = MediaStudy.report != null
            summary.text = MediaStudy.status()
        }
        toggle.setOnClickListener {
            if (MediaStudy.active) MediaStudy.stop()
            else if (MediaStudy.report == null) MediaStudy.start(activity)
            else AlertDialog.Builder(activity).setMessage("Replace the current report?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Start again") { _, _ -> MediaStudy.start(activity); refresh() }.show()
            refresh()
        }
        val dialog = AlertDialog.Builder(activity).setTitle("Media capabilities")
            .setView(ScrollView(activity).apply { addView(body) })
            .setNegativeButton("Close", null).create()
        val tick = object : Runnable {
            override fun run() {
                if (!dialog.isShowing) return
                refresh()
                body.postDelayed(this, 1000)
            }
        }
        dialog.setOnDismissListener { body.removeCallbacks(tick) }
        dialog.show()
        tick.run()
    }
}
