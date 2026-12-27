package com.mapsbledisplay

import android.content.Intent
import android.net.Uri
import android.view.WindowManager
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

internal class DiscoveryMenu(private val activity: MainActivity) {
    private val c get() = activity.applicationContext
    private val io = IconDiscovery.worker.asCoroutineDispatcher()
    private val create = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == android.app.Activity.RESULT_OK) it.data?.data?.let(::export)
    }

    private fun message(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
    private fun run(action: suspend () -> Unit) {
        activity.lifecycleScope.launch {
            try { action() }
            catch (_: Exception) {
                if (!activity.isDestroyed) message("Operation failed. Check storage, capacity or document destination.")
            }
        }
    }

    private fun export(uri: Uri) = run {
        if (uri.scheme != "content" || uri.authority != "com.android.externalstorage.documents") {
            message("Choose local internal storage in Files. Other providers are blocked.")
            return@run
        }
        val bytes = withContext(io) {
            val db = IconDiscovery.store(c)
            db.flush()
            ByteArrayOutputStream().use {
                exportSamples(it, db.items.values.toList(), FieldDiagnostics.export(c))
                it.toByteArray()
            }
        }
        withContext(Dispatchers.IO) {
            checkNotNull(c.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
        }
        message("Private copy exported. Clearing here does not delete exported copies.")
    }

    fun show(): Unit = run {
        val summary = withContext(io) { IconDiscovery.summary(c) }
        val enabled = IconDiscovery.enabled(c)
        val choices = arrayOf(if (enabled) "Disable discovery" else "Enable discovery",
            "Review temporary", "Inspect saved", "Export private ZIP", "Clear graphics…")
        AlertDialog.Builder(activity).setTitle("Icon discovery").setMessage(summary)
            .setNegativeButton("Close", null)
            .setPositiveButton("Actions") { _, _ ->
                AlertDialog.Builder(activity).setItems(choices) { _, i ->
                    when (i) {
                        0 -> if (enabled) {
                            IconDiscovery.setEnabled(c, false)
                            show()
                        } else AlertDialog.Builder(activity).setTitle("Enable across journeys?")
                            .setMessage("While Maps navigates, even without the watch, save simple arrow candidates privately until cleared. Filters can be wrong. Other simple icons stay briefly in memory for parked review. Disable anytime.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Enable") { _, _ ->
                                IconDiscovery.setEnabled(c, true)
                                show()
                            }.show()
                        1 -> inspect(false)
                        2 -> inspect(true)
                        3 -> create.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "application/zip"
                            putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                            putExtra(Intent.EXTRA_TITLE, "icon-review.zip")
                        })
                        4 -> AlertDialog.Builder(activity).setTitle("Disable and erase all graphics?")
                            .setMessage("Journey diagnostics and exported copies are separate.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Erase") { _, _ ->
                                IconDiscovery.setEnabled(c, false)
                                val app = c
                                IconDiscovery.worker.execute {
                                    val cleared = runCatching { IconDiscovery.clear(app) }.isSuccess
                                    activity.lifecycleScope.launch {
                                        if (!cleared) message("Could not clear all graphics. Retry before enabling.")
                                        show()
                                    }
                                }
                            }.show()
                    }
                }.show()
            }.show()
    }

    private fun inspect(saved: Boolean, index: Int = 0): Unit = run {
        val sample = withContext(io) {
            if (saved) IconDiscovery.store(c).items.toSortedMap().values.elementAtOrNull(index)
            else IconDiscovery.next()
        }
        if (sample == null) {
            message("No more samples")
            return@run
        }
        val image = ImageView(activity).apply {
            setImageBitmap(IconLibrary.decode(sample))
            setBackgroundColor(0xff808080.toInt())
            minimumHeight = (180 * resources.displayMetrics.density).toInt()
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val dialog = AlertDialog.Builder(activity).setTitle(if (saved) "Saved graphic" else "Temporary graphic")
            .setMessage("Only keep isolated maneuver symbols. Reject numbers, text, labels and other imagery.")
            .setView(image).setNegativeButton("Close", null)
        if (saved) dialog.setPositiveButton("Next") { _, _ -> inspect(true, index + 1) }
        else {
            fun decide(keep: Boolean) = run {
                withContext(io) { IconDiscovery.review(c, sample.id, keep) }
                inspect(false)
            }
            dialog.setNeutralButton("Discard") { _, _ -> decide(false) }
                .setPositiveButton("Keep icon") { _, _ -> decide(true) }
        }
        dialog.create().apply {
            window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            show()
        }
    }
}
