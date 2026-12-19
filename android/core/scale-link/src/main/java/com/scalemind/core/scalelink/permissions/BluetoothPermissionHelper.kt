package com.scalemind.core.scalelink.permissions

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

object BluetoothPermissionHelper {
    /**
     * Returns required runtime Bluetooth permissions for the given Android API level:
     * - API 31+ (Android 12+): BLUETOOTH_SCAN (neverForLocation) & BLUETOOTH_CONNECT
     * - API 23-30 (Android 6-11): ACCESS_FINE_LOCATION, BLUETOOTH, BLUETOOTH_ADMIN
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
                Manifest.permission.BLUETOOTH,
                Manifest.permission.BLUETOOTH_ADMIN,
            )
        }

    fun hasAllPermissions(context: Context, sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        requiredPermissions(sdkInt).all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
}
