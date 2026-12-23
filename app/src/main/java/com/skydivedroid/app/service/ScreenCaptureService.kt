package com.skydivedroid.app.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.util.Base64
import android.view.WindowManager
import com.skydivedroid.app.safety.UiNodeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicReference

class ScreenCaptureService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "result_data"
        private const val CHANNEL_ID = "skydive_capture_channel"
        val instance = AtomicReference<ScreenCaptureService?>(null)
    }

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var fullScreenW = 1080
    private var fullScreenH = 2400
    private var captureWidth = 540
    private var captureHeight = 1200

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data: Intent? = intent?.getParcelableExtra(EXTRA_DATA)
        if (resultCode == Activity.RESULT_OK && data != null) {
            setupProjection(resultCode, data)
            instance.set(this)
        }
        return START_NOT_STICKY
    }

    private fun startForegroundNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Skydive Vision", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("SkydiveDroid v6 Vision Active")
            .setContentText("In-memory transient vision (zero screen recording saved)")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1001, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1001, notif)
        }
    }

    private fun setupProjection(resultCode: Int, data: Intent) {
        teardownProjectionOnly()
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val (fullW, fullH) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
        fullScreenW = fullW.coerceAtLeast(1)
        fullScreenH = fullH.coerceAtLeast(1)

        val scale = (540f / minOf(fullScreenW, fullScreenH)).coerceAtMost(1f)
        captureWidth = (fullScreenW * scale).toInt().coerceAtLeast(360)
        captureHeight = (fullScreenH * scale).toInt().coerceAtLeast(640)

        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val proj = mgr.getMediaProjection(resultCode, data)
        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { teardown() }
        }, null)

        val reader = ImageReader.newInstance(captureWidth, captureHeight, PixelFormat.RGBA_8888, 2)
        virtualDisplay = proj.createVirtualDisplay(
            "SkydiveV6Display",
            captureWidth,
            captureHeight,
            resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            null
        )
        mediaProjection = proj
        imageReader = reader
    }

    suspend fun captureBase64Jpeg(
        quality: Int = 56,
        drawCoordGrid: Boolean = false,
        somNodes: List<UiNodeInfo> = emptyList()
    ): String? = withContext(Dispatchers.Default) {
        val image = imageReader?.acquireLatestImage() ?: return@withContext null
        try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * captureWidth
            val bmp = Bitmap.createBitmap(
                captureWidth + rowPadding / pixelStride,
                captureHeight,
                Bitmap.Config.ARGB_8888
            )
            bmp.copyPixelsFromBuffer(buffer)
            val cropped = Bitmap.createBitmap(bmp, 0, 0, captureWidth, captureHeight)
            bmp.recycle()

            if (isMostlyBlack(cropped)) {
                cropped.recycle()
                return@withContext null
            }

            if (drawCoordGrid) drawNormalizedGrid(cropped)
            else if (somNodes.isNotEmpty()) drawSetOfMarkBadges(cropped, somNodes)

            val out = ByteArrayOutputStream(32_768)
            cropped.compress(Bitmap.CompressFormat.JPEG, quality, out)
            cropped.recycle()
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } finally {
            image.close()
        }
    }

    private fun drawSetOfMarkBadges(bmp: Bitmap, nodes: List<UiNodeInfo>) {
        val canvas = Canvas(bmp)
        val sx = bmp.width.toFloat() / fullScreenW.toFloat()
        val sy = bmp.height.toFloat() / fullScreenH.toFloat()

        val boxPaint = Paint().apply {
            color = Color.argb(175, 59, 130, 246)
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
        }
        val tagBg = Paint().apply {
            color = Color.argb(235, 15, 23, 42)
            style = Paint.Style.FILL
        }
        val tagTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(253, 224, 71)
            textSize = 14f
        }

        nodes.filter { it.clickable || it.editable }.take(48).forEach { n ->
            val l = (n.left * sx).coerceIn(0f, bmp.width - 1f)
            val t = (n.top * sy).coerceIn(0f, bmp.height - 1f)
            val r = (n.right * sx).coerceIn(l + 2f, bmp.width.toFloat())
            val b = (n.bottom * sy).coerceIn(t + 2f, bmp.height.toFloat())
            canvas.drawRect(l, t, r, b, boxPaint)
            val label = "${n.id}"
            val tw = tagTxt.measureText(label) + 8f
            val bx = l.coerceAtMost((bmp.width - tw).coerceAtLeast(0f))
            val by = t.coerceAtLeast(16f)
            canvas.drawRoundRect(RectF(bx, by - 15f, bx + tw, by + 2f), 4f, 4f, tagBg)
            canvas.drawText(label, bx + 4f, by - 2f, tagTxt)
        }
    }

    private fun drawNormalizedGrid(bmp: Bitmap) {
        val canvas = Canvas(bmp)
        val linePaint = Paint().apply { color = Color.argb(95, 0, 255, 255); strokeWidth = 1.2f }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(220, 255, 255, 0); textSize = 16f }
        for (s in listOf(200, 400, 500, 600, 800)) {
            val x = bmp.width * (s / 1000f)
            val y = bmp.height * (s / 1000f)
            canvas.drawLine(x, 0f, x, bmp.height.toFloat(), linePaint)
            canvas.drawLine(0f, y, bmp.width.toFloat(), y, linePaint)
            canvas.drawText("$s", x + 3f, 20f, textPaint)
            canvas.drawText("$s", 4f, y - 4f, textPaint)
        }
    }

    private fun isMostlyBlack(bmp: Bitmap): Boolean {
        var dark = 0
        var total = 0
        for (y in 0 until bmp.height step 20) {
            for (x in 0 until bmp.width step 20) {
                val p = bmp.getPixel(x, y)
                val lum = ((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF)
                if (lum < 24) dark++
                total++
            }
        }
        return total > 0 && (dark.toFloat() / total) > 0.92f
    }

    private fun teardownProjectionOnly() {
        virtualDisplay?.release()
        imageReader?.close()
        mediaProjection?.stop()
        virtualDisplay = null
        imageReader = null
        mediaProjection = null
    }

    private fun teardown() {
        teardownProjectionOnly()
        instance.set(null)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
