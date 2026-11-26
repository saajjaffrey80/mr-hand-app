package com.example.mrhandapp

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.Executors
import kotlin.math.hypot

class MainActivity : AppCompatActivity() {

    private lateinit var viewFinder: PreviewView
    private lateinit var floatingWindow: LinearLayout
    private lateinit var webView: WebView
    private lateinit var handCursor: View
    private var handLandmarker: HandLandmarker? = null
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private var lastPinchTime = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        viewFinder = findViewById(R.id.viewFinder)
        floatingWindow = findViewById(R.id.floatingWindow)
        webView = findViewById(R.id.webView)
        handCursor = findViewById(R.id.handCursor)

        setupWebView()
        setupHandLandmarker()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 10)
        }
    }

    private fun setupWebView() {
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.userAgentString =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        webView.webViewClient = WebViewClient()
        webView.loadUrl("https://google.com")

        findViewById<Button>(R.id.btnWhatsapp).setOnClickListener { webView.loadUrl("https://whatsapp.com") }
        findViewById<Button>(R.id.btnGmail).setOnClickListener { webView.loadUrl("https://google.com") }
        findViewById<Button>(R.id.btnYoutube).setOnClickListener { webView.loadUrl("https://youtube.com") }
        findViewById<Button>(R.id.btnClose).setOnClickListener { floatingWindow.visibility = View.GONE }
    }

    private fun setupHandLandmarker() {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath("hand_landmarker.task")
            .build()

        val options = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumHands(1)
            .setResultListener { result, _ -> handleHandResult(result) }
            .build()

        handLandmarker = HandLandmarker.createFromOptions(this, options)
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(viewFinder.surfaceProvider)
            }

            val imageAnalyzer = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
                .also {
                    it.setAnalyzer(cameraExecutor) { imageProxy ->
                        val rotatedBitmap = rotateBitmap(
                            imageProxy.toBitmap(),
                            imageProxy.imageInfo.rotationDegrees.toFloat()
                        )
                        val mpImage = BitmapImageBuilder(rotatedBitmap).build()
                        handLandmarker?.detectAsync(mpImage, SystemClock.uptimeMillis())
                        imageProxy.close()
                    }
                }

            cameraProvider.unbindAll()
            cameraProvider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, preview, imageAnalyzer)
        }, ContextCompat.getMainExecutor(this))
    }

    private fun rotateBitmap(bitmap: Bitmap, degrees: Float): Bitmap {
        if (degrees == 0f) return bitmap
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun handleHandResult(result: HandLandmarkerResult) {
        val landmarks = result.landmarks().firstOrNull() ?: run {
            runOnUiThread { handCursor.visibility = View.GONE }
            return
        }

        val wrist = landmarks[0]
        val thumbTip = landmarks[4]
        val indexTip = landmarks[8]
        val middleTip = landmarks[12]

        val screenX = indexTip.x() * viewFinder.width
        val screenY = indexTip.y() * viewFinder.height

        val isOpenPalm = indexTip.y() < wrist.y() - 0.25f && middleTip.y() < wrist.y() - 0.25f
        val pinchDistance = hypot((thumbTip.x() - indexTip.x()).toDouble(), (thumbTip.y() - indexTip.y()).toDouble())
        val isPinching = pinchDistance < 0.05

        runOnUiThread {
            handCursor.visibility = View.VISIBLE
            handCursor.x = screenX - (handCursor.width / 2f)
            handCursor.y = screenY - (handCursor.height / 2f)

            if (isOpenPalm && floatingWindow.visibility == View.GONE) {
                floatingWindow.visibility = View.VISIBLE
            }

            if (isPinching && System.currentTimeMillis() - lastPinchTime > 800) {
                lastPinchTime = System.currentTimeMillis()
                triggerVirtualClick(screenX, screenY)
            }
        }
    }

    private fun triggerVirtualClick(x: Float, y: Float) {
        val downTime = SystemClock.uptimeMillis()
        val eventTime = SystemClock.uptimeMillis()

        val rootView = window.decorView.findViewById<View>(android.R.id.content)
        val loc = IntArray(2)
        rootView.getLocationOnScreen(loc)
        val screenTouchX = x + loc[0]
        val screenTouchY = y + loc[1]

        val downEvent = MotionEvent.obtain(downTime, eventTime, MotionEvent.ACTION_DOWN, screenTouchX, screenTouchY, 0)
        val upEvent = MotionEvent.obtain(downTime, eventTime + 50, MotionEvent.ACTION_UP, screenTouchX, screenTouchY, 0)

        rootView.dispatchTouchEvent(downEvent)
        rootView.dispatchTouchEvent(upEvent)

        downEvent.recycle()
        upEvent.recycle()
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
        handLandmarker?.close()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 10 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        }
    }
}
