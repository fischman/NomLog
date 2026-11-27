package org.fischman.m2fp.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.fischman.m2fp.App
import org.fischman.m2fp.BarcodeDecoder
import org.fischman.m2fp.Nav
import org.fischman.m2fp.Screen
import java.time.LocalDate

private const val WIDTH = 1280
private const val HEIGHT = 720

/** Scans a product barcode with the camera and goes on to the quantity screen for the food it belongs to. */
@Composable
fun ScanScreen(app: App, nav: Nav, date: LocalDate, meal: Int) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var error by remember { mutableStateOf<String?>(null) }
    var missing by remember { mutableStateOf<Long?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        if (!it) error = "Scanning needs the camera permission."
    }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }

    fun found(barcode: Long) {
        if (missing != null || nav.current !is Screen.Scan) return
        val food = app.userDb.foodByBarcode(barcode) ?: app.foodDb.byBarcode(barcode)
        if (food == null) missing = barcode
        else { nav.pop(); nav.push(Screen.Quantity(food, 1.0, false, null, date, meal)) }
    }

    missing?.let { b ->
        AlertDialog(onDismissRequest = { missing = null },
            text = { Text("No food with barcode $b." + if (app.foodDb.available) "" else "\n\n${app.foodDb.error}") },
            confirmButton = { TextButton(onClick = { missing = null; nav.pop(); nav.push(Screen.FoodEdit(null, b)) }) { Text("Create food") } },
            dismissButton = { TextButton(onClick = { missing = null }) { Text("Scan again") } })
    }

    Scaffold(topBar = { TopBar("Scan barcode", onBack = { nav.pop() }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(error ?: "Point the camera at the barcode.", Modifier.padding(16.dp),
                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            if (granted) {
                val camera = remember { BarcodeCamera(context, onBarcode = ::found, onError = { error = it }) }
                DisposableEffect(Unit) { onDispose { camera.close() } }
                // The frames are landscape; the system turns them upright for a portrait screen.
                AndroidView(modifier = Modifier.weight(1f).aspectRatio(HEIGHT.toFloat() / WIDTH, matchHeightConstraintsFirst = true),
                    factory = { c ->
                        SurfaceView(c).apply {
                            holder.setFixedSize(WIDTH, HEIGHT)
                            holder.addCallback(object : SurfaceHolder.Callback {
                                override fun surfaceCreated(h: SurfaceHolder) {}
                                override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) = camera.open(h.surface)
                                override fun surfaceDestroyed(h: SurfaceHolder) = camera.close()
                            })
                        }
                    })
            }
        }
    }
}

/** The back camera, showing its picture on a surface and looking for a barcode in every frame it can keep up with. */
private class BarcodeCamera(private val context: Context, private val onBarcode: (Long) -> Unit, private val onError: (String) -> Unit) {
    private val main = Handler(context.mainLooper)
    private var thread: HandlerThread? = null
    private var device: CameraDevice? = null
    private var reader: ImageReader? = null

    @Synchronized
    fun open(preview: Surface) {
        if (thread != null) return
        val t = HandlerThread("camera").also { it.start(); thread = it }
        val handler = Handler(t.looper)
        try {
            val manager = context.getSystemService(CameraManager::class.java)
            val id = manager.cameraIdList.firstOrNull {
                manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: manager.cameraIdList.firstOrNull() ?: return fail("This device has no camera.")
            val decoder = BarcodeDecoder()
            val frames = ImageReader.newInstance(WIDTH, HEIGHT, ImageFormat.YUV_420_888, 2).also { reader = it }
            var y = ByteArray(0)
            frames.setOnImageAvailableListener({ r ->
                val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                val (w, h) = image.width to image.height
                try {
                    val plane = image.planes[0]
                    if (y.size != w * h) y = ByteArray(w * h)
                    for (row in 0 until h) {
                        plane.buffer.position(row * plane.rowStride)
                        plane.buffer.get(y, row * w, w)
                    }
                } finally {
                    image.close()
                }
                decoder.decode(y, w, h)?.let { code -> main.post { onBarcode(code) } }
            }, handler)
            manager.openCamera(id, context.mainExecutor, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    device = camera
                    val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(preview)
                        addTarget(frames.surface)
                        set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                    }.build()
                    camera.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                        listOf(OutputConfiguration(preview), OutputConfiguration(frames.surface)), context.mainExecutor,
                        object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(session: CameraCaptureSession) {
                                try { session.setRepeatingRequest(request, null, handler) } catch (e: Exception) { fail("Camera: ${e.message}") }
                            }
                            override fun onConfigureFailed(session: CameraCaptureSession) = fail("The camera could not be set up.")
                        }))
                }
                override fun onDisconnected(camera: CameraDevice) { close(); fail("The camera was disconnected.") }
                override fun onError(camera: CameraDevice, code: Int) { close(); fail("Camera error $code.") }
            })
        } catch (e: SecurityException) {
            fail("Scanning needs the camera permission.")
        } catch (e: Exception) {
            fail("Camera: ${e.message}")
        }
    }

    private fun fail(message: String) { main.post { onError(message) } }

    @Synchronized
    fun close() {
        try { device?.close() } catch (e: Exception) {}
        device = null
        // The reader is closed on the camera thread, after any frame that thread is still reading: closing it
        // from here would pull the frame's buffer away under the reader's listener.
        val r = reader
        reader = null
        val t = thread
        thread = null
        if (t != null) Handler(t.looper).post { r?.close() } else r?.close()
        t?.quitSafely()
    }
}
