package com.scalemind.core.scalelink.permissions

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat

object BluetoothPermissionHelper {
    /**
     * Runtime permissions to request via ActivityResultLauncher:
     * - API 31+ (Android 12+): BLUETOOTH_SCAN (neverForLocation) & BLUETOOTH_CONNECT
     * - API 23-30 (Android 6-11): ACCESS_FINE_LOCATION only (BLUETOOTH/BLUETOOTH_ADMIN are install-time)
     */
    fun requiredPermissions(sdkInt: Int = Build.VERSION.SDK_INT): List<String> =
        if (sdkInt >= Build.VERSION_CODES.S) {
            listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
            )
        } else {
            listOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
            )
        }

    fun hasAllPermissions(context: Context, sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        hasScanPermission(context, sdkInt) && hasConnectPermission(context, sdkInt)

    fun hasScanPermission(context: Context, sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        if (sdkInt >= Build.VERSION_CODES.S) {
            isGranted(context, Manifest.permission.BLUETOOTH_SCAN)
        } else {
            isGranted(context, Manifest.permission.ACCESS_FINE_LOCATION)
        }

    fun hasConnectPermission(context: Context, sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        if (sdkInt >= Build.VERSION_CODES.S) {
            isGranted(context, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            isGranted(context, Manifest.permission.BLUETOOTH)
        }

    /**
     * On Android 6-11 (API 23-30), BLE scans and Classic discovery silently return zero results
     * if device Location Services are switched off.
     */
    fun isLocationServiceRequired(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        sdkInt < Build.VERSION_CODES.S

    fun isLocationEnabled(context: Context, sdkInt: Int = Build.VERSION.SDK_INT): Boolean {
        if (!isLocationServiceRequired(sdkInt)) return true
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                lm.isLocationEnabled
            } else {
                @Suppress("DEPRECATION")
                lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                    lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            }
        }.getOrDefault(false)
    }

    fun isBluetoothHardwarePresent(context: Context): Boolean {
        val pm = context.packageManager
        return pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH) ||
            pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
    }

    private fun isGranted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
