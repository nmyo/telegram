package org.nerogram.client

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executors

@Composable
internal fun DeviceScanner(settings: AccountSettings, client: Client, busy: Boolean) {
    val ctx = LocalContext.current
    var scanning by remember { mutableStateOf(false) }
    var link by remember { mutableStateOf<String?>(null) }
    fun notifyUser(label: String) = Toast.makeText(ctx, ctx.ui(label), Toast.LENGTH_LONG).show()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) scanning = true else notifyUser("请允许使用相机后重试")
    }
    Entry(ctx.ui("添加设备"), ctx.ui("扫描新设备上显示的 Telegram 登录二维码"), R.drawable.ic_profile_qr, !busy) {
        permission.launch(Manifest.permission.CAMERA)
    }
    if (scanning) AlertDialog(onDismissRequest = { scanning = false },
        title = { Text(ctx.ui("添加设备")) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(ctx.ui("扫描新设备上显示的 Telegram 登录二维码"))
                CameraPreview { value ->
                    scanning = false
                    when {
                        value == null -> notifyUser("无法启动相机")
                        !loginQr.matches(value) -> notifyUser("请扫描 Telegram 登录二维码")
                        else -> link = value
                    }
                }
            }
        }, confirmButton = { TextButton({ scanning = false }) { Text(ctx.ui("取消")) } })
    link?.let { value ->
        AlertDialog(onDismissRequest = { link = null }, title = { Text(ctx.ui("允许新设备登录？")) },
            text = { Text(ctx.ui("新设备将能访问你的云端聊天。仅在你自己的设备上登录。")) },
            dismissButton = { TextButton({ link = null }) { Text(ctx.ui("取消")) } },
            confirmButton = { Button({
                if (link != value) return@Button
                link = null
                settings.send(td("confirmQrCodeAuthentication", "link" to value)) { session ->
                    if (session.type == "session") {
                        notifyUser(if (session.optBoolean("is_password_pending")) "请在新设备上输入两步验证密码" else "设备已添加")
                        client.devices()
                    } else notifyUser("授权失败，请刷新二维码后重试")
                }
            }) { Text(ctx.ui("允许登录")) } })
    }
}

@Composable
private fun CameraPreview(result: (String?) -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember(ctx) { PreviewView(ctx).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    AndroidView({ view }, Modifier.fillMaxWidth().aspectRatio(1f))
    DisposableEffect(owner, view) {
        val main = ContextCompat.getMainExecutor(ctx)
        val worker = Executors.newSingleThreadExecutor()
        val preview = Preview.Builder().build().apply { setSurfaceProvider(view.surfaceProvider) }
        val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        var active = true
        var provider: ProcessCameraProvider? = null
        val reader = QRCodeReader()
        analysis.setAnalyzer(worker) { frame ->
            try {
                val decoded = decodeLoginFrame(frame, reader)
                main.execute { if (active) { active = false; result(decoded) } }
            } catch (_: ReaderException) {
                // No readable QR code in this frame.
            } finally {
                frame.close()
            }
        }
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            if (active) try {
                val camera = future.get()
                provider = camera
                val selector = if (camera.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA))
                    CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
                camera.bindToLifecycle(owner, selector, preview, analysis)
            } catch (_: Exception) {
                active = false
                result(null)
            }
        }, main)
        onDispose {
            active = false
            analysis.clearAnalyzer()
            provider?.unbind(preview, analysis)
            worker.shutdown()
        }
    }
}

// CameraX YUV_420_888 has one byte per luminance pixel; rows may include padding.
private fun decodeLoginFrame(frame: ImageProxy, reader: QRCodeReader): String {
    val plane = frame.planes.first()
    val data = plane.buffer.duplicate()
    val side = minOf(frame.width, frame.height)
    val pixels = ByteArray(side * side)
    val start = (frame.height - side) / 2 * plane.rowStride + (frame.width - side) / 2
    repeat(side) { row ->
        data.position(start + row * plane.rowStride)
        data.get(pixels, row * side, side)
    }
    val y = PlanarYUVLuminanceSource(pixels, side, side, 0, 0, side, side, false)
    return reader.decode(BinaryBitmap(HybridBinarizer(y))).text
}
