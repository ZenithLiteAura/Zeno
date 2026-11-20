package com.ZenithLiteAura.app.nezo.ui.announce

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.ZenithLiteAura.app.nezo.platform.announce.Announcement
import com.ZenithLiteAura.app.nezo.ui.warningTagColors
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 公告级别 → (中文标签, 颜色)。info 蓝 / warning 橙 / critical 红。 */
@Composable
fun announcementLevelStyle(level: String): Pair<String, Color> {
    val cs = MiuixTheme.colorScheme
    return when (level.lowercase()) {
        "critical" -> "重要" to cs.error
        "warning" -> "警告" to warningTagColors().content
        else -> "通知" to cs.primary
    }
}

/**
 * 应用内公告弹窗（MiUiX OverlayDialog）。
 *
 * 顶部级别色条 + 标题；正文可滚动；`url` 非空才显示「查看详情」。
 * critical 级别点遮罩/返回不关闭，只能点「知道了」。
 */
@Composable
fun AnnouncementDialog(
    announcement: Announcement,
    onDismiss: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val (levelLabel, levelColor) = announcementLevelStyle(announcement.level)
    val critical = announcement.level.equals("critical", ignoreCase = true)
    val title = announcement.title(zh = true).ifBlank { "公告" }
    val body = announcement.body(zh = true)
    val url = announcement.url

    // critical 级别：「知道了」冷却 5 秒，倒计时结束才能关闭
    var dismissCountdown by remember(announcement.id) {
        mutableIntStateOf(if (critical) 5 else 0)
    }
    LaunchedEffect(announcement.id, critical) {
        while (dismissCountdown > 0) {
            delay(1000)
            dismissCountdown -= 1
        }
    }

    OverlayDialog(
        show = true,
        onDismissRequest = { if (!critical) onDismiss() },
    ) {
        Column(Modifier.fillMaxWidth()) {
            // 顶部级别色条
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(levelColor, RoundedCornerShape(2.dp)),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 14.dp),
            ) {
                Text(
                    text = levelLabel,
                    style = MiuixTheme.textStyles.footnote2,
                    color = levelColor,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = title,
                    style = MiuixTheme.textStyles.title2,
                    color = cs.onSurface,
                )
                if (body.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = body,
                        style = MiuixTheme.textStyles.body2,
                        color = cs.onSurfaceVariantSummary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (url.isNotBlank()) {
                    TextButton(
                        text = "查看详情",
                        onClick = { onOpenUrl(url) },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        colors = ButtonDefaults.textButtonColors(
                            color = cs.secondaryContainer,
                            textColor = cs.onSecondaryContainer,
                        ),
                    )
                }
                // 主按钮：critical 级别冷却 5 秒，倒计时结束后才能关
                Button(
                    onClick = onDismiss,
                    enabled = dismissCountdown == 0,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) {
                    Text(if (dismissCountdown > 0) "知道了 ($dismissCountdown)" else "知道了")
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}