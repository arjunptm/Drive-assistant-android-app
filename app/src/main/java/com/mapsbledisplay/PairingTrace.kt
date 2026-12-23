package com.mapsbledisplay

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log

/** Debug validation only. Call with fixed stage labels and boolean/numeric outcomes. */
internal object PairingTrace {
    fun event(context: Context, stage: String) {
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
            Log.i("KeychainPairing", stage)
    }
}
