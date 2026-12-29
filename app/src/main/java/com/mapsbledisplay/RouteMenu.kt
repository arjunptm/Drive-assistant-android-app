package com.mapsbledisplay

import android.content.Intent
import android.widget.Button
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The only way to start detailed recording is the explicit parked route selection. */
internal class RouteMenu(private val a: MainActivity) {
    private val io = ControlledCapture.writer.asCoroutineDispatcher()
    private val root get() = ControlledCapture.root(a)
    private val listener get() = MapsNotificationListenerService.connected.value
    private var selected: RouteJournal? = null
    private val document = a.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val s = selected
        selected = null
        if (result.resultCode != android.app.Activity.RESULT_OK) return@registerForActivityResult
        val uri = result.data?.data
        if (s == null || uri?.scheme != "content" || uri.authority != "com.android.externalstorage.documents" ||
            ControlledCapture.active) {
            message("Export cancelled. Retry from saved tests and choose internal storage in Files.")
            return@registerForActivityResult
        }
        val app = a.applicationContext
        ControlledCapture.writer.execute {
            val ok = runCatching {
                checkNotNull(app.contentResolver.openOutputStream(uri,"wt")).use { s.export(it) }
            }.isSuccess
            a.lifecycleScope.launch {
                message(if (ok) "Private ZIP exported. Original retained." else "Export incomplete. Retry to a fresh file.")
            }
        }
    }

    fun bind(button: Button) {
        a.lifecycleScope.launch {
            a.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    val label = ControlledCapture.status()?.let { "Stop · $it" } ?: a.getString(R.string.route_recording)
                    button.text = label + if (listener) "" else "\nMaps listener unavailable"
                    delay(1000)
                }
            }
        }
        button.setOnClickListener {
            if (ControlledCapture.active) {
                button.text = "Saving…"
                ControlledCapture.stop { a.lifecycleScope.launch { saved() } }
            } else {
                AlertDialog.Builder(a).setTitle("Navigation tests · parked only")
                    .setItems(arrayOf("Route 01A · Spring Hill", "Route 01B · Park West", "Custom test", "Saved tests and export", "Parked rehearsal")) { _, i ->
                        when (i) {
                            4 -> ParkedCheck.offer(a)
                            3 -> saved()
                            else -> start(listOf("01A","01B","custom")[i])
                        }
                    }.show()
            }
        }
    }

    private fun message(text: String) = Toast.makeText(a,text,Toast.LENGTH_LONG).show()

    private fun start(route: String) {
        AlertDialog.Builder(a).setTitle("Record $route?")
            .setMessage("Records actual Maps directions, road names, graphics and delivery events locally until you stop or the app process ends. No other switches needed. Start before Maps navigation. Stop here when parked." +
                if (listener) "" else "\n\nListener unavailable. No Maps updates until it reconnects.")
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Start recording") { _, _ ->
                a.lifecycleScope.launch {
                    val journal = withContext(io) { runCatching { RouteJournal.start(root,route) }.getOrNull() }
                    if (journal == null || ControlledCapture.active) message("Unable to start. Check storage or active test.")
                    else {
                        ControlledCapture.begin(a,journal)
                        message("Recording $route")
                    }
                }
            }.show()
    }

    private fun saved() {
        if (ControlledCapture.active) return
        a.lifecycleScope.launch {
            val list = withContext(io) { runCatching { RouteJournal.list(root) }.getOrNull() }
            if (list == null || list.isEmpty()) {
                message(if (list == null) "Could not read saved tests" else "No saved tests")
                return@launch
            }
            val labels = list.map { s ->
                s.route+" · "+s.status+" · "+s.duration/1000+" s\n"+s.posts+" posts · "+s.icons+
                    " graphics · "+s.bytes/1024+" KiB · gaps "+s.dropped
            }
            AlertDialog.Builder(a).setTitle("Saved tests · newest first")
                .setItems(labels.toTypedArray()) { _, i -> options(list[i], labels[i]) }.show()
        }
    }

    private fun options(s: RouteJournal, summary: String) {
        AlertDialog.Builder(a).setTitle(summary)
            .setMessage("Contains real navigation data. Save to internal storage in Files and transfer privately. Keep incomplete sessions for review.")
            .setPositiveButton("Export ZIP") { _, _ ->
                selected = s
                try {
                    document.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        type = "application/zip"
                        addCategory(Intent.CATEGORY_OPENABLE)
                        putExtra(Intent.EXTRA_LOCAL_ONLY,true)
                        putExtra(Intent.EXTRA_TITLE,"navigation-"+s.route+".zip")
                    })
                } catch (_: Exception) { message("Local file picker unavailable") }
            }.setNegativeButton("Close",null)
            .setNeutralButton("Delete…") { _, _ ->
                AlertDialog.Builder(a).setMessage("Erase this test from the app? Exported copies remain.")
                    .setNegativeButton("Cancel",null).setPositiveButton("Erase") { _, _ ->
                        ControlledCapture.writer.execute {
                            val ok = runCatching { s.delete() }.isSuccess
                            a.lifecycleScope.launch { message(if (ok) "Test deleted" else "Could not delete all files") }
                        }
                    }.show()
            }.show()
    }
}
