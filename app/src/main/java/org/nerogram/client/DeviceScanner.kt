package org.nerogram.client

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.TorchState
import androidx.lifecycle.Observer
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalConfiguration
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

internal const val QR_LOGIN = "通过二维码登录"

@Composable
internal fun DeviceScannerEntry(busy: Boolean, open: (String) -> Unit) {
    val ctx = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) open(QR_LOGIN)
        else Toast.makeText(ctx, ctx.ui("请允许使用相机后重试"), Toast.LENGTH_LONG).show()
    }
    Entry(ctx.ui("添加设备"), ctx.ui("扫描新设备上显示的 Telegram 登录二维码"), R.drawable.ic_profile_qr, !busy) {
        permission.launch(Manifest.permission.CAMERA)
    }
}

@Composable
internal fun DeviceScanner(settings: AccountSettings, client: Client, back: () -> Unit) {
    val ctx = LocalContext.current
    var link by remember { mutableStateOf<String?>(null) }
    fun notifyUser(label: String) = Toast.makeText(ctx, ctx.ui(label), Toast.LENGTH_LONG).show()
    ScannerContent(back, link == null) { value ->
        when {
            value == null -> { notifyUser("无法启动相机"); back() }
            !loginQr.matches(value) -> { notifyUser("请扫描 Telegram 登录二维码"); back() }
            else -> link = value
        }
    }
    link?.let { value ->
        AlertDialog(onDismissRequest = { link = null }, title = { Text(ctx.ui("允许新设备登录？")) },
            text = { Text(ctx.ui("新设备将能访问你的云端聊天。仅在你自己的设备上登录。")) },
            dismissButton = { TextButton({ link = null }) { Text(ctx.ui("取消")) } },
            confirmButton = { Button({
                if (link != value) return@Button
                link = null
                back()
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
private fun ScannerContent(close: () -> Unit, scanning: Boolean, result: (String?) -> Unit) {
    val ctx = LocalContext.current
    var camera by remember(scanning) { mutableStateOf<Camera?>(null) }
    val edge = minOf(360.dp, LocalConfiguration.current.screenHeightDp.dp * .46f)
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(close) { Icon(painterResource(R.drawable.ic_player_back), ctx.ui("返回"), tint = Color.White) }
            Text(ctx.ui(QR_LOGIN), Modifier.padding(start = 6.dp), style = MaterialTheme.typography.titleLarge,
                color = Color.White)
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            if (scanning) ScannerBody(edge, camera, { camera = it }, result)
        }
    }
}

@Composable
private fun ScannerBody(edge: androidx.compose.ui.unit.Dp, camera: Camera?, ready: (Camera) -> Unit,
    result: (String?) -> Unit) {
    val ctx = LocalContext.current
    val gap = (edge * .23f).coerceIn(16.dp, 64.dp)
    val site = SpanStyle(background = Color(0xFF282828), fontWeight = FontWeight.SemiBold)
    Text(buildAnnotatedString {
        append(ctx.ui("前往") + " ")
        withStyle(site) { append(" getdesktop.telegram.org ") }
        append(" " + ctx.ui("或") + "\n")
        withStyle(site) { append(" web.telegram.org ") }
        append(" " + ctx.ui("获取二维码"))
    }, Modifier.padding(horizontal = 12.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge, color = Color.White)
    Spacer(Modifier.height(gap))
    Box(Modifier.size(minOf(edge, LocalConfiguration.current.screenWidthDp.dp * .67f)).aspectRatio(1f)) {
        Box(Modifier.fillMaxSize().padding(6.dp).clip(RoundedCornerShape(6.dp))) {
            CameraPreview(ready, result)
        }
        // Keep the guide outside the camera image.
        Canvas(Modifier.matchParentSize()) {
            val inset = 2.dp.toPx()
            val length = size.minDimension * .09f
            val radius = length * .36f
            val corner = Path().apply {
                moveTo(inset, length)
                lineTo(inset, inset + radius)
                quadraticTo(inset, inset, inset + radius, inset)
                lineTo(length, inset)
            }
            repeat(4) { rotate(it * 90f) {
                drawPath(corner, Color.White, style = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round))
            } }
        }
    }
    Spacer(Modifier.height(gap))
    Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
        camera?.takeIf { it.cameraInfo.hasFlashUnit() }?.let { TorchButton(it) }
    }
}

@Composable
private fun TorchButton(camera: Camera) {
    val owner = LocalLifecycleOwner.current
    val ctx = LocalContext.current
    var on by remember(camera) { mutableStateOf(false) }
    DisposableEffect(camera, owner) {
        val observer = Observer<Int> { on = it == TorchState.ON }
        camera.cameraInfo.torchState.observe(owner, observer)
        onDispose { camera.cameraInfo.torchState.removeObserver(observer) }
    }
    FilledIconToggleButton(on, { camera.cameraControl.enableTorch(it) }, Modifier.size(54.dp),
        colors = IconButtonDefaults.filledIconToggleButtonColors(containerColor = Color(0xFF272727),
            contentColor = Color.White, checkedContainerColor = Color.White, checkedContentColor = Color.Black)) {
        Icon(painterResource(R.drawable.ic_scanner_torch), ctx.ui("手电筒"))
    }
}

@Composable
private fun CameraPreview(ready: (Camera) -> Unit, result: (String?) -> Unit) {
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
                ready(camera.bindToLifecycle(owner, selector, preview, analysis))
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
