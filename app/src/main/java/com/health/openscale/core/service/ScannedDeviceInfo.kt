// Ported from openScale (GPLv3) for Void OpenHealth.
package com.health.openscale.core.service

import android.util.SparseArray
import java.util.UUID

data class ScannedDeviceInfo(
    var name: String,
    val address: String,
    val rssi: Int,
    val serviceUuids: List<UUID>,
    val manufacturerData: SparseArray<ByteArray>?,
    val serviceData: Map<UUID, ByteArray> = emptyMap(),
    var isSupported: Boolean = false,
    var determinedHandlerDisplayName: String? = null
)
