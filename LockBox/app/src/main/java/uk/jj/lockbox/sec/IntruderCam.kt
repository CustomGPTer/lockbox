// SPDX-License-Identifier: GPL-3.0-only
// LockBox – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.lockbox.sec

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import uk.jj.lockbox.vault.Prefs
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/** Takes one front-camera photo after a wrong try, if the user has switched that on and allowed the camera. */
object IntruderCam {
    private val executor = Executors.newSingleThreadExecutor()

    fun allowed(activity: FragmentActivity) =
        ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    fun capture(activity: FragmentActivity, onJpeg: (ByteArray) -> Unit) {
        if (!Prefs.intruderPhoto || !allowed(activity)) return
        try {
            val future = ProcessCameraProvider.getInstance(activity)
            val main = ContextCompat.getMainExecutor(activity)
            future.addListener({
                try {
                    val provider = future.get()
                    val capture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
                    provider.unbindAll()
                    provider.bindToLifecycle(activity, CameraSelector.DEFAULT_FRONT_CAMERA, capture)
                    capture.takePicture(executor, object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(image: ImageProxy) {
                            try {
                                val buf = image.planes[0].buffer
                                val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
                                val rot = image.imageInfo.rotationDegrees
                                image.close()
                                shrink(bytes, rot)?.let(onJpeg)
                            } catch (_: Throwable) {
                            } finally {
                                main.execute { try { provider.unbindAll() } catch (_: Exception) {} }
                            }
                        }

                        override fun onError(exception: ImageCaptureException) {
                            main.execute { try { provider.unbindAll() } catch (_: Exception) {} }
                        }
                    })
                } catch (_: Throwable) {
                }
            }, main)
        } catch (_: Throwable) {
        }
    }

    private fun shrink(jpeg: ByteArray, rotation: Int): ByteArray? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, o)
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= 1024) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val turned = if (rotation != 0) Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rotation.toFloat()) }, true) else bmp
        return ByteArrayOutputStream().also { turned.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    }
}
