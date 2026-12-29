package com.mapsbledisplay

import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AlertDialog
import com.mapsbledisplay.NavigationSession.Post

/** No phone notifications, archive reads or simulated source attribution.
 * A visibly artificial opacity pattern checks transport without inventing an arrow. */
internal object ParkedSequence {
    val steps = listOf(
        "0.2 mi · Turn left onto TEST Lane",
        "0.1 mi · Turn left onto TEST Lane",
        "250 ft · Take exit 17 for TEST",
        "Take exit 17 for TEST",
        "Make a U-turn at TEST Lane",
        "Rerouting"
    )

    private fun bars(n: Int) = IntArray(n*n) { index ->
        val x = index % n * 100 / n
        val y = index / n * 100 / n
        when {
            y !in 22..77 -> 0
            x in 15..43 -> -1
            x in 56..84 -> 0x7fffffff
            else -> 0
        }
    }

    fun testImage() = ArtCodec.pair(bars(135), bars(101))
}

internal object ParkedCheck {
    private val main = Handler(Looper.getMainLooper())
    private var dialog: AlertDialog? = null
    private var step: Runnable? = null

    fun stop(clear: Boolean = true) {
        val visible = dialog ?: return
        dialog = null
        step?.let { main.removeCallbacks(it) }
        step = null
        visible.dismiss()
        if (clear) BleManager.sendRaw("end||")
    }

    fun offer(activity: MainActivity) {
        AlertDialog.Builder(activity).setTitle("Parked rehearsal")
            .setMessage("Stop Maps and open Navigation on the watch. This 18-second test sends fictional TEST directions. Look for a left turn, white and gray bars on the test exit, then a U-turn label without an arrow. A text-only link shows no bars.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Start test") { _, _ -> start(activity) }
            .show()
    }

    private fun start(activity: MainActivity) {
        if (dialog != null || ControlledCapture.active || !MapsNotificationListenerService.testAvailable() ||
            BleManager.state.value != BleManager.State.CONNECTED) {
            AlertDialog.Builder(activity).setMessage("Connect the watch and stop navigation and recording first.")
                .setPositiveButton("Close", null).show()
            return
        }
        val view = AlertDialog.Builder(activity).setTitle("Parked rehearsal")
            .setMessage("TEST").setNegativeButton("Stop") { _, _ -> stop() }
            .setOnCancelListener { stop() }.show()
        dialog = view
        val session = NavigationSession()
        val picture = ParkedSequence.testImage()
        var index = 0
        val task = object : Runnable {
            override fun run() {
                if (dialog !== view) return
                if (index == ParkedSequence.steps.size) return stop()
                val title = ParkedSequence.steps[index++]
                val mode = if (BleManager.artEnabled) "Artwork capable" else "Text only"
                view.setMessage("$mode · $index / 6\n$title")
                val f = GuidanceFields(title, null)
                when (val post = f.post04(session, "test", true, "navigation")) {
                    is Post.Guidance -> BleManager.send(post.nav,
                        image = if (f.reason04() == "exit" && BleManager.artEnabled) picture else null)
                    else -> BleManager.sendRaw("end||")
                }
                if (dialog === view) main.postDelayed(this, 3000)
            }
        }
        step = task
        task.run()
    }
}
