package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.example.ui.wenku.LocalWenkuMainSurface
import com.example.ui.wenku.WenkuGlassSurface
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.glassTitleColor

/**
 * 紧凑型顶栏（参考图样式）：大标题 / 胶囊搜索框 / 右侧圆形工具按钮，全部合并到最上面一行。
 * 书库与发现页共用；卡片圆角统一 8–12dp，不再使用大圆角玻璃大块。
 */
@Composable
fun CompactTopTitle(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    color: Color = glassTitleColor(),
) {
    val reduce = LocalReduceMotion.current
    androidx.compose.foundation.layout.Column(
        modifier = modifier.then(
            if (onClick != null && !reduce) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier
        ),
    ) {
        Text(
            text = title,
            color = color,
            fontFamily = com.example.ui.theme.AppFonts.Serif,
            fontWeight = FontWeight.Bold,
            fontSize = 26.sp,
            lineHeight = 32.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                color = color.copy(alpha = 0.55f),
                fontSize = 10.sp,
                letterSpacing = 1.4.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun CompactSearchPill(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    onSubmit: (() -> Unit)? = null,
    onFocusChange: ((Boolean) -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val pillShape = RoundedCornerShape(22.dp)
    val surface: @Composable (Modifier, @Composable () -> Unit) -> Unit = { mod, content ->
        if (LocalWenkuMainSurface.current) {
            // 高透高斯模糊玻璃：低不透明度着色 + 大半径模糊 + 细玻璃描边
            WenkuGlassSurface(
                modifier = mod.border(0.5.dp, colors.outlineVariant.copy(alpha = 0.28f), pillShape),
                shape = pillShape,
                tint = colors.surface.copy(alpha = if (colors.surface.luminance() < 0.5f) 0.26f else 0.36f),
                blur = 28.dp,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) { content() }
        } else {
            Box(
                mod
                    .shadow(4.dp, pillShape)
                    .background(colors.surface.copy(alpha = 0.42f), pillShape)
                    .border(0.5.dp, colors.outlineVariant.copy(alpha = 0.35f), pillShape)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) { content() }
        }
    }
    surface(
        modifier
            .heightIn(min = 44.dp)
            .testTag("compact_search_pill"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = hint,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(19.dp),
            )
            Box(Modifier.weight(1f)) {
                if (value.isEmpty()) {
                    Text(
                        text = hint,
                        color = colors.onSurface.copy(alpha = 0.48f),
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.CenterStart),
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = LocalTextStyle.current.merge(
                        TextStyle(color = colors.onSurface, fontSize = 14.sp)
                    ),
                    cursorBrush = SolidColor(colors.primary),
                    keyboardOptions = KeyboardOptions(imeAction = if (onSubmit != null) ImeAction.Search else ImeAction.Default),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit?.invoke() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { onFocusChange?.invoke(it.isFocused) }
                        .testTag("compact_search_input"),
                )
            }
            trailing?.invoke(this)
        }
    }
}

@Composable
fun CompactCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    tint: Color? = null,
    badge: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val bg = if (selected) colors.primary else colors.surface.copy(alpha = 0.86f)
    val fg = tint ?: if (selected) colors.onPrimary else colors.onSurface
    Box(modifier = modifier.size(44.dp), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(bg)
                .border(0.5.dp, colors.outlineVariant.copy(alpha = if (selected) 0f else 0.35f), CircleShape)
                .clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = fg,
                modifier = Modifier.size(20.dp),
            )
        }
        badge?.invoke()
    }
}
