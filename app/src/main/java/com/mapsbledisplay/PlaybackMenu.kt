package com.mapsbledisplay

import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class PlaybackMenu(private val activity: MainActivity) {
    private val trial get() = MediaWatcher.trial
    private val export = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val report = trial.report()
        activity.lifecycleScope.launch {
            val saved = report != null && withContext(Dispatchers.IO) {
                try {
                    activity.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter()?.use {
                        it.write(report)
                        true
                    } ?: false
                } catch (_: Exception) { false }
            }
            Toast.makeText(activity, if (saved) "Playback trace exported" else "Export failed",
                Toast.LENGTH_LONG).show()
        }
    }

    fun show() {
        val pad = (16 * activity.resources.displayMetrics.density).toInt()
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val status = TextView(activity).apply {
            textSize = 17f
            setPadding(0, 0, 0, pad)
        }
        body.addView(status)
        val rows = RadioGroup(activity)
        val choices = Strategy.values().associateWith { mode ->
            RadioButton(activity).apply {
                id = View.generateViewId()
                text = activity.getString(R.string.playback_strategy, mode.name, mode.label)
                minimumHeight = 3 * pad
                setPadding(pad / 2, pad / 2, 0, pad / 2)
                rows.addView(this, LinearLayout.LayoutParams(-1, -2))
            }
        }
        body.addView(rows)
        fun button(label: String) = Button(activity).apply {
            isAllCaps = false
            text = label
            body.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        val baseline = button("Return to A")
        val toggle = button("Start recording")
        val save = button("Export stopped trace")
        body.addView(TextView(activity).apply {
            setText(R.string.playback_notice)
            setPadding(0, pad / 2, 0, pad)
        })
        fun refresh() {
            val active = trial.recording
            val state = if (active) "Recording" else "Off"
            status.text = activity.getString(R.string.playback_status, trial.mode.name, state,
                trial.size, MediaWatcher.sessionStatus())
            rows.check(choices.getValue(trial.mode).id)
            toggle.text = if (active) "Stop recording" else "Start recording"
            save.isEnabled = !active && trial.size > 0
            baseline.isEnabled = trial.mode != Strategy.A
        }
        fun begin() {
            trial.start()
            MediaWatcher.snapshotTrial()
            refresh()
        }
        choices.forEach { (mode, row) -> row.setOnClickListener { trial.select(mode); refresh() } }
        baseline.setOnClickListener { trial.select(Strategy.A); refresh() }
        toggle.setOnClickListener {
            if (trial.recording) {
                trial.stop()
                refresh()
            } else if (trial.size == 0) begin()
            else AlertDialog.Builder(activity)
                .setMessage("Replace the previous in-memory trace?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Replace") { _, _ -> begin() }.show()
        }
        save.setOnClickListener { export.launch("playback-e1.txt") }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Playback diagnostics")
            .setView(ScrollView(activity).apply { addView(body) })
            .setPositiveButton("Done", null).create()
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
