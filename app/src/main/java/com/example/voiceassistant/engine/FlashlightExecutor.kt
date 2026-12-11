package com.example.voiceassistant.engine

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Torch control intentionally needs no CAMERA runtime permission on Android 6+. */
class FlashlightExecutor(context: Context) {
    private val appContext = context.applicationContext
    private val cameraManager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    suspend fun setEnabled(enabled: Boolean): String = withContext(Dispatchers.IO) {
        val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
            runCatching {
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }.getOrDefault(false)
        } ?: throw IllegalStateException("This device has no camera flash")
        cameraManager.setTorchMode(cameraId, enabled)
        if (enabled) "Flashlight on." else "Flashlight off."
    }
}
