package com.mapsbledisplay

import android.annotation.SuppressLint
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid

@SuppressLint("MissingPermission")
object CompanionPairing {
    var inProgress = false
        private set

    private fun prefs(c: Context) = c.getSharedPreferences("enrolled_peer", Context.MODE_PRIVATE)
    private fun manager(c: Context) = c.getSystemService(CompanionDeviceManager::class.java)
    fun isSupported(c: Context) = Build.VERSION.SDK_INT >= 29 &&
        c.packageManager.hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP)
    fun pairedAddress(c: Context): String? = prefs(c).getString("address", null)
    fun isPaired(c: Context) = pairedAddress(c) != null
    fun matches(c: Context, address: String) = pairedAddress(c)?.equals(address, true) == true

    // Called only after the user-selected secure socket has connected and Android reports a bond.
    fun remember(c: Context, address: String) = prefs(c).edit().putString("address", address).commit()

    @Suppress("DEPRECATION")
    fun ensureObserving(c: Context) {
        if (Build.VERSION.SDK_INT < 31) return
        val address = pairedAddress(c) ?: return
        try { manager(c)?.startObservingDevicePresence(address) } catch (_: RuntimeException) { }
    }

    @Suppress("DEPRECATION")
    fun removeAssociation(c: Context, address: String) {
        val mgr = manager(c) ?: return
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                mgr.myAssociations.filter { it.deviceMacAddress?.toString()?.equals(address, true) == true }
                    .forEach { mgr.disassociate(it.id) }
            } else mgr.disassociate(address)
        } catch (_: RuntimeException) { }
    }

    @Suppress("DEPRECATION")
    private fun clearUntrustedAssociations(mgr: CompanionDeviceManager) {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                mgr.myAssociations.forEach { mgr.disassociate(it.id) }
            } else mgr.associations.forEach { mgr.disassociate(it) }
        } catch (_: RuntimeException) { }
    }

    fun forget(c: Context): Boolean {
        val old = pairedAddress(c)
        DeviceService.stop(c)
        val removed = prefs(c).edit().clear().commit()
        if (old != null) removeAssociation(c, old)
        return removed
    }

    @Suppress("DEPRECATION")
    fun start(context: Context, onDialog: (IntentSender) -> Unit, onFailed: (String) -> Unit) {
        if (!isSupported(context) || isPaired(context) || inProgress) return
        val mgr = manager(context) ?: return
        val filter = BluetoothLeDeviceFilter.Builder().setScanFilter(
            ScanFilter.Builder().setServiceUuid(ParcelUuid(BleManager.SERVICE_UUID)).build()
        ).build()
        val request = AssociationRequest.Builder().addDeviceFilter(filter).build()
        BleManager.disconnect()
        clearUntrustedAssociations(mgr)
        inProgress = true
        try {
            mgr.associate(request, object : CompanionDeviceManager.Callback() {
                override fun onDeviceFound(chooserLauncher: IntentSender) = onDialog(chooserLauncher)
                override fun onAssociationPending(intentSender: IntentSender) = onDialog(intentSender)
                override fun onFailure(error: CharSequence?) {
                    inProgress = false
                    onFailed("Association failed")
                }
            }, null)
        } catch (_: RuntimeException) {
            inProgress = false
            onFailed("Association unavailable")
        }
    }

    @Suppress("DEPRECATION")
    fun finish(context: Context, result: Intent? = null) {
        val selectedByUser = inProgress
        inProgress = false
        if (!selectedByUser || result == null || isPaired(context)) return
        val address = if (Build.VERSION.SDK_INT >= 33)
            result.getParcelableExtra(CompanionDeviceManager.EXTRA_ASSOCIATION, AssociationInfo::class.java)
                ?.deviceMacAddress?.toString()
        else result.getParcelableExtra<ScanResult>(CompanionDeviceManager.EXTRA_DEVICE)?.device?.address
        if (address != null) {
            if (Permissions.hasBle(context)) BleManager.enroll(address)
            else removeAssociation(context, address)
        }
    }
}
