package com.hoowhoami.echomusic.mobile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
fun VipBadge(lib: Library) {
    val account = lib.shelf
    var opened by remember(account) { mutableStateOf(false) }
    var attempt by remember(account) { mutableIntStateOf(0) }
    var loading by remember(account) { mutableStateOf(true) }
    var failed by remember(account) { mutableStateOf(false) }
    var terms by remember(account) { mutableStateOf<List<VipTerm>>(emptyList()) }
    LaunchedEffect(account, attempt) {
        loading = true
        failed = false
        try {
            terms = lib.api.call("user_vip_detail").vipTerms()
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            failed = true
        } finally {
            loading = false
        }
    }
    val badge = terms.firstOrNull()?.type
    val tone = badge?.let { Color(it.tone) } ?: muted
    val fg = lerp(ink, tone, .68f)
    val shape = RoundedCornerShape(5.dp)
    Box(
        Modifier.height(30.dp)
            .clip(shape)
            .clickable { opened = true }
            .semantics { contentDescription = "查看 VIP 信息" },
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            Modifier.background(tone.copy(.10f), shape)
                .border(1.dp, tone.copy(.25f), shape)
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph("diamond", 14, fg)
            Spacer(Modifier.width(3.dp))
            Label(
                badge?.label
                    ?: when {
                        loading -> "VIP …"
                        failed -> "VIP 查询"
                        else -> "NOVIP"
                    },
                11,
                fg,
                true,
            )
        }
    }
    if (opened)
        AlertDialog(
            onDismissRequest = { opened = false },
            title = { Text("会员信息") },
            text = {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Label(lib.username, 16, bold = true)
                    if (loading)
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 14.dp))
                    if (failed) Label("无法刷新会员信息，请稍后重试", 14, muted, lines = 2)
                    if (terms.isNotEmpty() || !loading && !failed)
                        for (type in Membership.entries) {
                            val term = terms.find { it.type == type }
                            Row(
                                Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Glyph("diamond", 20, if (term == null) muted else Color(type.tone))
                                Label(
                                    type.label,
                                    15,
                                    bold = true,
                                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                                )
                                Label(
                                    if (term == null) "未开通" else "已开通",
                                    13,
                                    if (term == null) muted else tint,
                                )
                            }
                            if (term != null) {
                                Label("开始　" + term.from.ifBlank { "未提供" }, 13, muted, lines = 2)
                                Label("到期　" + term.until.ifBlank { "未提供" }, 13, muted, lines = 2)
                            }
                        }
                }
            },
            confirmButton = { TextButton(onClick = { opened = false }) { Text("关闭") } },
            dismissButton = {
                TextButton(enabled = !loading, onClick = { attempt++ }) { Text("刷新") }
            },
        )
}
