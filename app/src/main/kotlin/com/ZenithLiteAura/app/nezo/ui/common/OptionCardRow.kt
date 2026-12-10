package com.ZenithLiteAura.app.nezo.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 单选弹窗里的选项卡片（全 App 共用）。
 *
 * 结构：左侧徽章 + 标题/副标题 + 右侧选中指示。
 * 选中项用主色容器底 + 实心蓝勾，未选中用 surfaceContainer + 灰色空圆。
 *
 * 左右只留 8dp：弹窗本身已有内边距，卡片再缩太多会显得浮在半空。
 *
 * @param badge 左侧方块里的短文字（如 `1080` / `1` / `D`）；传空串则不显示徽章，标题左对齐铺满
 */
@Composable
fun OptionCardRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    badge: String = "",
    subtitle: String = "",
    modifier: Modifier = Modifier,
) {
    val cs = MiuixTheme.colorScheme
    val hasBadge = badge.isNotBlank()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) cs.primaryContainer else cs.surfaceContainer)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (hasBadge) {
            Box(
                modifier = Modifier
                    .size(width = 46.dp, height = 34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    // 选中时也用灰底：整行是主色容器底，徽章再用主色会和行底糊成一片
                    .background(cs.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = badge,
                    style = MiuixTheme.textStyles.headline2,
                    // 灰底上用主文字色，亮色/深色主题下都够清晰
                    color = if (selected) cs.onSurface else cs.onSurfaceVariantSummary,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.headline2,
                color = if (selected) cs.onPrimaryContainer else cs.onSurface,
                maxLines = 1,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MiuixTheme.textStyles.footnote2,
                    color = if (selected) {
                        cs.onPrimaryContainer.copy(alpha = 0.72f)
                    } else {
                        cs.onSurfaceVariantSummary
                    },
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        if (selected) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(cs.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MiuixIcons.Ok,
                    contentDescription = "已选中",
                    modifier = Modifier.size(13.dp),
                    tint = cs.onPrimary,
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(cs.surfaceVariant),
            )
        }
    }
}

/** 选项之间的固定间距，配合 [OptionCardRow] 使用。 */
val OptionCardGap = 6.dp
