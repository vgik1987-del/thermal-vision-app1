package com.thermalapp

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.os.Bundle
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.serenegiant.usb.USBMonitor
import com.serenegiant.usb.UVCCamera
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    companion object {
        // Разрешение тепловизора
        const val CAM_W = 640
        const val CAM_H = 512
        // Детекция на каждом N-м кадре: при 50 fps получаем ~16 FPS инференса,
        // а превью остаются честными 50 fps
        const val FRAME_SKIP = 3
        const val FPS = 50
    }

    private lateinit var usbMonitor: USBMonitor
    private var uvcCamera: UVCCamera? = null
    private lateinit var overlay: OverlayView
    private lateinit var detector: Detector
    private val detectExecutor = Executors.newSingleThreadExecutor()
    private var frameCounter = 0L
    private var surfaceReady: Surface? = null
    private var cameraReady = false
    private var previewStarted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        overlay = findViewById(R.id.overlay)
        detector = Detector(this)

        requestPermissions()
        GpsService.start(this)

        val preview = findViewById<SurfaceView>(R.id.preview)
        preview.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                surfaceReady = holder.surface
                startPreviewIfReady()
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                surfaceReady = null
                stopCamera()
            }
        })

        usbMonitor = USBMonitor(this, object : USBMonitor.OnDeviceConnectListener {
            override fun onAttach(device: UsbDevice) {
                usbMonitor.requestPermission(device)
            }

            override fun onDettach(device: UsbDevice) {
                stopCamera()
            }

            override fun onConnect(
                device: UsbDevice,
                ctrlBlock: USBMonitor.UsbControlBlock,
                createNew: Boolean
            ) {
                stopCamera()
                val cam = UVCCamera()
                cam.open(ctrlBlock)
                openPreviewSize(cam)
                cam.setFrameCallback({ frame -> onFrame(frame) }, UVCCamera.PIXEL_FORMAT_NV21)
                uvcCamera = cam
                cameraReady = true
                startPreviewIfReady()
            }

            override fun onDisconnect(device: UsbDevice, ctrlBlock: USBMonitor.UsbControlBlock) {
                stopCamera()
            }

            override fun onCancel(device: UsbDevice) {}
        })
        usbMonitor.register()
    }

    /** Пытаемся задать родное разрешение тепловизора; если MJPEG не поддержан — YUYV */
    private fun openPreviewSize(cam: UVCCamera) {
        try {
            val ok = cam.setPreviewSize(CAM_W, CAM_H, 1, FPS, UVCCamera.FRAME_FORMAT_MJPEG, 1.0f)
            if (!ok) {
                cam.setPreviewSize(CAM_W, CAM_H, 1, FPS, UVCCamera.FRAME_FORMAT_YUYV, 1.0f)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun startPreviewIfReady() {
        val cam = uvcCamera ?: return
        val s = surfaceReady ?: return
        if (previewStarted) return
        try {
            cam.setPreviewDisplay(s)
            cam.startPreview()
            previewStarted = true
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun stopCamera() {
        try {
            uvcCamera?.stopPreview()
            uvcCamera?.close()
        } catch (_: Exception) {
        }
        uvcCamera = null
        cameraReady = false
        previewStarted = false
    }

    /** Колбэк кадра из потока libuvc — не блокируем его, детекцию уводим в отдельный поток */
    private fun onFrame(frame: ByteArray) {
        frameCounter++
        if (frameCounter % FRAME_SKIP != 1L) return
        val data = frame.copyOf()
        detectExecutor.execute {
            val boxes = detector.detectNv21(data, CAM_W, CAM_H)
            overlay.post { overlay.setDetections(boxes) }
        }
    }

    private fun requestPermissions() {
        val need = ArrayList<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) need.add(Manifest.permission.CAMERA)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION)
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (need.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, need.toTypedArray(), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        // Обновление строки GPS: гоняем лёгкий таймер, пока экран жив
        overlay.keepGpsUpdating(true)
    }

    override fun onPause() {
        overlay.keepGpsUpdating(false)
        super.onPause()
    }

    override fun onDestroy() {
        stopCamera()
        usbMonitor.unregister()
        detector.close()
        super.onDestroy()
    }
}
