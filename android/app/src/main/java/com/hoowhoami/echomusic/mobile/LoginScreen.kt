package com.hoowhoami.echomusic.mobile

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.*

private fun qr(url: String): ImageBitmap {
    val bits = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 640, 640)
    val pixels =
        IntArray(640 * 640) {
            if (bits[it % 640, it / 640]) android.graphics.Color.BLACK
            else android.graphics.Color.WHITE
        }
    return Bitmap.createBitmap(pixels, 640, 640, Bitmap.Config.ARGB_8888).asImageBitmap()
}

@Composable
fun Login(nav: Navigation) {
    var method by remember { mutableIntStateOf(0) }
    val qr = remember(method) { QrRefresh() }
    Refreshable(qr.loading && qr.attempt > 0, qr::reload, enabled = qr.visible && !qr.loading) {
        LoginForm(nav, method, qr) { method = it }
    }
}

private class QrRefresh {
    var attempt by mutableIntStateOf(0)
    var loading by mutableStateOf(false)
    var visible by mutableStateOf(false)
    fun reload() { attempt++ }
}

@Composable
private fun LoginForm(nav: Navigation, method: Int, qr: QrRefresh, select: (Int) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Horizontal {
            Pill("验证码登录", active = method == 0) { select(0) }
            Pill("扫码登录", active = method == 1) { select(1) }
            Pill("QQ 登录", "brand-qq", method == 2) { select(2) }
        }
        when (method) {
            0 -> SmsLogin(nav)
            1 -> QrLogin(nav, qr)
            else -> QqLinkedLogin(nav, qr)
        }
        Label(
            "登录请求由本机直接发送至酷狗。登录信息使用 Android 密钥库加密保存。",
            13,
            muted,
            lines = 4,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
}

private suspend fun Navigation.completeLogin(data: org.json.JSONObject) {
    currentCoroutineContext().ensureActive()
    try {
        library.login(data)
    } catch (e: java.security.GeneralSecurityException) {
        throw MusicError("无法安全保存登录信息，请检查设备密钥库")
    }
    p.message = "登录成功"
    back()
}

@Composable
private fun QrLogin(nav: Navigation, refresh: QrRefresh) {
    val attempt = refresh.attempt
    DisposableEffect(refresh) {
        refresh.visible = true
        onDispose { refresh.visible = false }
    }
    var image by remember(attempt) { mutableStateOf<ImageBitmap?>(null) }
    var message by remember(attempt) { mutableStateOf("正在获取二维码…") }
    var failed by remember(attempt) { mutableStateOf(false) }
    LaunchedEffect(attempt) {
        refresh.loading = true
        try {
            val api = nav.library.api
            val key = api.call("login_qr_key").child("data").text("qrcode", "key")
            if (key.isBlank()) throw MusicError("未能获取二维码")
            image =
                withContext(Dispatchers.Default) {
                    qr(
                        "https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode=" +
                            android.net.Uri.encode(key)
                    )
                }
            refresh.loading = false
            message = SCAN_WAIT
            val account =
                withTimeoutOrNull(150_000) { api.waitForScan(key) { message = it } }
                    ?: throw MusicError("等待扫码超时，请重新获取")
            nav.completeLogin(account)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            message = e.readable()
            failed = true
            refresh.loading = false
            image = null
        }
    }
    Box(
        Modifier.size(246.dp).clip(RoundedCornerShape(18.dp)).background(tile),
        contentAlignment = Alignment.Center,
    ) {
        val code = image
        if (code != null) Image(code, "登录二维码", Modifier.fillMaxSize())
        else if (failed) Glyph("qrcode", 68, muted) else CircularProgressIndicator()
    }
    Label(message, 15, lines = 3)
    if (image != null || failed)
        Pill(if (failed) "重新获取" else "刷新二维码", "refresh", true, refresh::reload)
}

@Composable
private fun SmsLogin(nav: Navigation) {
    val lib = nav.library
    val scope = rememberCoroutineScope()
    // Intentionally keep the phone number and one-time code out of saved state and preferences.
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var choices by remember { mutableStateOf(emptyList<LoginChoice>()) }
    var until by remember { mutableLongStateOf(lib.nextSmsAt) }
    fun seconds() = ((until - SystemClock.elapsedRealtime() + 999) / 1000).toInt().coerceAtLeast(0)
    var remaining by remember { mutableIntStateOf(seconds()) }
    LaunchedEffect(until) {
        remaining = seconds()
        while (remaining > 0) {
            delay(500)
            remaining = seconds()
        }
    }

    fun submit(send: Boolean, account: LoginChoice? = null) {
        if (busy.isNotEmpty() || (send && lib.nextSmsAt > SystemClock.elapsedRealtime())) return
        busy = if (send) "send" else "login"
        notice = ""
        scope.launch {
            try {
                if (send) {
                    lib.api.sendCode(phone)
                    lib.nextSmsAt = SystemClock.elapsedRealtime() + 60_000
                    until = lib.nextSmsAt
                    remaining = seconds()
                    code = ""
                    choices = emptyList()
                    notice = "验证码已发送，请查看短信"
                } else {
                    val result = lib.api.signInByCode(phone, code, account)
                    choices = result.loginChoices()
                    if (choices.isEmpty()) nav.completeLogin(result.child("data"))
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                notice = e.readable()
            } finally {
                busy = ""
            }
        }
    }
    Column(
        Modifier.widthIn(max = 460.dp).fillMaxWidth().padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Label("手机号登录", 23, bold = true)
        Label("使用绑定酷狗账号的中国大陆手机号", 14, muted, lines = 2)
        OutlinedTextField(
            value = phone,
            onValueChange = { input ->
                val next =
                    input
                        .filter { it in '0'..'9' }
                        .let { if (it.startsWith("86") && it.length == 13) it.drop(2) else it }
                        .take(11)
                if (next != phone) {
                    phone = next
                    code = ""
                    notice = ""
                    choices = emptyList()
                }
            },
            label = { Text("手机号") },
            prefix = { Text("+86  ") },
            modifier = Modifier.fillMaxWidth(),
            enabled = busy.isEmpty(),
            singleLine = true,
            isError = phone.length == 11 && !validMobile(phone),
            shape = RoundedCornerShape(14.dp),
            keyboardOptions =
                KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next),
        )
        OutlinedTextField(
            value = code,
            onValueChange = {
                code = it.filter { ch -> ch in '0'..'9' }.take(8)
                choices = emptyList()
                notice = ""
            },
            label = { Text("验证码") },
            modifier = Modifier.fillMaxWidth(),
            enabled = busy.isEmpty(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions =
                KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Done,
                ),
            shape = RoundedCornerShape(14.dp),
            trailingIcon = {
                TextButton(
                    onClick = { submit(true) },
                    enabled = validMobile(phone) && busy.isEmpty() && remaining == 0,
                ) {
                    Text(
                        when {
                            busy == "send" -> "发送中…"
                            remaining > 0 -> "${remaining} 秒后重发"
                            else -> "获取验证码"
                        }
                    )
                }
            },
        )
        if (notice.isNotEmpty()) Label(notice, 14, tint, lines = 4)
        if (choices.isEmpty()) {
            Button(
                onClick = { submit(false) },
                enabled = validMobile(phone) && validOtp(code) && busy.isEmpty(),
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(if (busy == "login") "正在登录…" else "登录酷狗账号")
            }
        } else {
            Label(if (busy.isEmpty()) "请选择要登录的酷狗账号" else "正在登录…", 16, bold = true)
            choices.forEach { account ->
                Option("user-circle", account.label, account.id) { submit(false, account) }
            }
        }
        Label("请勿将验证码告诉他人。应用不会读取你的短信。", 13, muted, lines = 2)
    }
}

@Composable
private fun QqLinkedLogin(nav: Navigation, qr: QrRefresh) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var ready by remember { mutableStateOf(false) }
    var missing by remember { mutableStateOf(false) }
    Label("使用 QQ 关联的酷狗账号", 19, bold = true)
    if (!ready) {
        Label(
            "请先在另一台设备的酷狗音乐或酷狗概念版中选择 QQ 登录。确认是你要使用的账号，再用该酷狗客户端扫码授权 EchoMusic。",
            14,
            muted,
            lines = 6,
        )
        Label("此方式需要酷狗客户端确认，不能直接用 QQ 扫码。", 13, tint, lines = 3)
        Button(onClick = { ready = true }) { Text("已用 QQ 登录酷狗，显示授权码") }
        TextButton(
            onClick = {
                val target =
                    listOf("com.kugou.android.lite", "com.kugou.android").firstNotNullOfOrNull {
                        context.packageManager.getLaunchIntentForPackage(it)
                    }
                missing = target == null || runCatching { context.startActivity(target) }.isFailure
            }
        ) {
            Text("打开本机酷狗查看账号")
        }
        if (missing) Label("未检测到酷狗客户端，可在另一台设备登录。", 13, muted, lines = 2)
    } else {
        Label("请用已通过 QQ 登录的酷狗客户端扫码并确认", 14, muted, lines = 2)
        QrLogin(nav, qr)
        TextButton(onClick = { ready = false }) { Text("返回账号说明") }
    }
}
