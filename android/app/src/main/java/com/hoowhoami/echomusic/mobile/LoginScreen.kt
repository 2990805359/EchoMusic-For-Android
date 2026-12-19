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
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf("验证码登录", "扫码登录", "QQ 登录", "微信登录").forEachIndexed { index, title ->
                val selected = method == index
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                        .background(if (selected) tint.copy(alpha = .13f) else tile)
                        .clickable { select(index) }.padding(vertical = 9.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val color = if (selected) tint else ink
                    Glyph(listOf("device-mobile", "qrcode", "brand-qq", "brand-wechat")[index], 19, color)
                    Label(title, 12, color, selected)
                }
            }
        }
        when (method) {
            0 -> SmsLogin(nav)
            1 -> QrLogin(nav, qr)
            2 -> QrLogin(nav, qr, "QQ")
            3 -> WechatLogin(nav, qr)
        }
        Label(
            "登录信息使用 Android 密钥库加密保存。",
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
private fun QrLogin(nav: Navigation, refresh: QrRefresh, provider: String = "酷狗", server: String? = null) {
    if (provider != "酷狗") Label(provider + "扫码登录", 19, bold = true)
    val attempt = refresh.attempt
    DisposableEffect(refresh) {
        refresh.visible = true
        onDispose { refresh.visible = false }
    }
    var image by remember(refresh, attempt) { mutableStateOf<ImageBitmap?>(null) }
    var message by remember(refresh, attempt) { mutableStateOf("正在获取二维码…") }
    var failed by remember(refresh, attempt) { mutableStateOf(false) }
    LaunchedEffect(refresh, attempt) {
        refresh.loading = true
        try {
            val api = nav.library.api
            val session = when (provider) {
                "微信" -> wechatApi(requireNotNull(server))
                "QQ" -> api.call("login_qq_qr_create")
                else -> api.call("login_qr_key").child("data")
            }
            val key = session.text("qrcode", "key")
            image = withContext(Dispatchers.Default) {
                when (provider) {
                    "QQ" -> decodeQr(key)
                    "微信" -> {
                        val raw = session.child("qrcode").text("qrcodebase64")
                        if (raw.isNotBlank()) decodeQr(raw)
                        else {
                            val uuid = session.text("uuid")
                            require(uuid.isNotBlank())
                            qr("https://open.weixin.qq.com/connect/confirm?uuid=" + android.net.Uri.encode(uuid))
                        }
                    }
                    else -> {
                        if (key.isBlank()) throw MusicError("未能获取二维码")
                        qr("https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode=" + android.net.Uri.encode(key))
                    }
                }
            }
            refresh.loading = false
            message = if (provider == "酷狗") SCAN_WAIT else "请使用" + provider + "扫码并确认登录"
            val account = withTimeoutOrNull(150_000) {
                if (provider == "酷狗") api.waitForScan(key) { message = it }
                else api.waitForSocialScan(session, server) { message = it }
            } ?: throw MusicError("等待扫码超时，请重新获取")
            nav.completeLogin(account)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            message = if (e is MusicError) e.readable() else provider + "二维码加载失败，请重试"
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
        if (code != null) Image(code, provider + "登录二维码", Modifier.fillMaxSize().background(Color.White).padding(10.dp))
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


private fun decodeQr(raw: String): ImageBitmap {
    val bytes = android.util.Base64.decode(raw.substringAfter(','), android.util.Base64.DEFAULT)
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    require(bounds.outWidth in 1..2048 && bounds.outHeight in 1..2048)
    return requireNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)).asImageBitmap()
}

@Composable
private fun WechatLogin(nav: Navigation, refresh: QrRefresh) {
    val prefs = nav.library.prefs
    var address by remember { mutableStateOf(prefs.getString("wxServer", "").orEmpty()) }
    var server by remember { mutableStateOf(address) }
    if (server.isNotEmpty()) {
        QrLogin(nav, refresh, "微信", server)
        TextButton(onClick = { server = "" }) { Text("更改微信登录服务") }
    } else {
        Label("微信扫码登录", 19, bold = true)
        Label("请输入自己部署的桌面端酷狗 API 的 HTTPS 地址。该服务会处理授权码和登录凭据，请勿使用陌生服务。", 14, muted, lines = 6)
        OutlinedTextField(address, { address = it.trim() }, singleLine = true, label = { Text("桌面端 API 地址") })
        Button(enabled = address.startsWith("https://") && android.net.Uri.parse(address).host?.isNotBlank() == true,
            onClick = {
                server = address.trimEnd('/')
                prefs.edit().putString("wxServer", server).apply()
            }) { Text("显示微信二维码") }
    }
}
