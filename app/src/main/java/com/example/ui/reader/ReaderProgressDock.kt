package com.example.ui.reader

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import com.example.i18n.AppLanguage
import com.example.i18n.AppLocale
import com.example.ui.components.LocalRenderQuality
import com.example.ui.design.DesignTokens
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.wenkuBlockPointer
import kotlin.math.abs
import kotlin.math.roundToInt

/** Read only on opening. No layout-state writes or extra composition on ordinary turns. */
internal class ReaderPageSlot {
    var viewport: LayoutCoordinates? = null
    var body: LayoutCoordinates? = null
    fun bounds(): IntRect? {
        val parent = viewport?.takeIf { it.isAttached } ?: return null
        val page = body?.takeIf { it.isAttached && it.size.width > 0 && it.size.height > 0 } ?: return null
        return IntRect(parent.localPositionOf(page, Offset.Zero).round(), page.size)
    }
}

internal fun scrubberEntryLabel() =
    if (AppLocale.language == AppLanguage.EN) "Browse pages" else "快速翻页"

internal fun previewLabel(position: Float, pages: Int): String {
    val f = position.coerceIn(0f, 1f)
    val value = if (pages > 1) ((pages - 1) * f).roundToInt() + 1 else (f * 100).roundToInt()
    return if (AppLocale.language == AppLanguage.EN) {
        if (pages > 1) "Page $value / $pages" else "Chapter · $value%"
    } else {
        if (pages > 1) "本章第 $value / $pages 页" else "本章 · $value%"
    }
}

/** Lock once to the dominant axis. A seek cannot turn into a carousel halfway through. */
@Composable
internal fun Modifier.openScrubberOnLift(enabled: Boolean, open: () -> Unit): Modifier {
    val latest by rememberUpdatedState(open)
    if (!enabled) return this
    return pointerInput(Unit) {
        val threshold = 32.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.isConsumed || currentEvent.changes.size != 1) return@awaitEachGesture
            var owns = false
            while (true) {
                val p = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                if (p.id != down.id || p.isConsumed) break
                val delta = p.position - down.position
                if (!owns) {
                    val slop = viewConfiguration.touchSlop
                    if (maxOf(abs(delta.x), abs(delta.y)) <= slop) {
                        if (!p.pressed) break
                        continue
                    }
                    if (-delta.y <= slop || -delta.y < 1.2f * abs(delta.x)) break
                    owns = true
                }
                val up = p.changedToUp()
                p.consume()
                if (!p.pressed) {
                    if (up && -delta.y >= threshold) latest()
                    break
                }
            }
        }
    }
}

/** 扁平阅读底栏：固定宽度的纯色矩形，无圆角收缩与描边变形。 */
@Composable
internal fun ReaderProgressDock(
    preview: String?, paper: Color, outline: Color, ink: Color,
    content: @Composable RowScope.() -> Unit,
) {
    val active = preview != null
    Box(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .background(paper)
            .clip(RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = DesignTokens.SpaceComfortable)
            .then(if (active) Modifier.clearAndSetSemantics { }.wenkuBlockPointer() else Modifier),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
            content = content)
        if (active) Text(
            preview.orEmpty(), fontSize = DesignTokens.TypeLabel, color = ink, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(min = 1.dp)
                .padding(horizontal = 40.dp).testTag("reader-drag-preview")
                .clearAndSetSemantics { })
    }
}
