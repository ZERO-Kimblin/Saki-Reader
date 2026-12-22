package com.example.library

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.i18n.tr
import com.example.source.NovelComment
import com.example.source.NovelCommentReply
import com.example.source.SearchBook
import com.example.source.SourceResult
import com.example.ui.components.AppToast
import com.example.ui.components.pullOutClickable
import com.example.ui.wenku.WenkuIconButton
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import kotlinx.coroutines.launch

/**
 * 作品评论二级页面：全屏展示站点评论区（支持分页、回复展开/加载更多、刷新与重试）。
 * 匿名可读（Novelia 论坛公开接口）；轻书架需要已登录账号。
 */
@Composable
fun NovelCommentsDialog(book: SearchBook, sourceName: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val key = book.sourceId to book.id
    var items by remember(key) { mutableStateOf<List<NovelComment>>(emptyList()) }
    var page by remember(key) { mutableIntStateOf(0) }
    var total by remember(key) { mutableIntStateOf(0) }
    var canLoadMore by remember(key) { mutableStateOf(false) }
    var loading by remember(key) { mutableStateOf(false) }
    var loadingMore by remember(key) { mutableStateOf(false) }
    var error by remember(key) { mutableStateOf<String?>(null) }
    var replyLoadingId by remember(key) { mutableStateOf<String?>(null) }

    fun load(reset: Boolean) {
        if (loading || loadingMore) return
        val next = if (reset) 1 else page + 1
        if (!reset && !canLoadMore) return
        if (reset) {
            loading = true
            error = null
        } else {
            loadingMore = true
        }
        scope.launch {
            when (val r = NovelComments.load(context, book.sourceId, book.id, next)) {
                is SourceResult.Success -> {
                    val result = r.data
                    val merged = if (reset) result.items else (items + result.items).distinctBy { it.id }
                    items = merged
                    page = result.page
                    total = maxOf(result.total, merged.size)
                    canLoadMore = result.canLoadMore
                    error = null
                }
                is SourceResult.Error -> {
                    error = r.exception.message ?: tr("评论加载失败")
                    if (reset) canLoadMore = false
                }
            }
            loading = false
            loadingMore = false
        }
    }

    fun loadReplies(root: NovelComment) {
        if (replyLoadingId != null || !NovelComments.isSupported(book.sourceId)) return
        replyLoadingId = root.id
        scope.launch {
            val next = root.replies.size / 50 + 1
            when (val r = NovelComments.loadReplies(context, book.sourceId, book.id, root.id, next)) {
                is SourceResult.Success -> {
                    val extra = r.data
                    items = items.map { item ->
                        if (item.id != root.id) item else {
                            val merged = (item.replies + extra).distinctBy { it.id }
                            item.copy(
                                replies = merged,
                                repliesLoaded = extra.isEmpty() || merged.size >= item.replyCount,
                            )
                        }
                    }
                }
                is SourceResult.Error -> AppToast.makeText(
                    context, r.exception.message ?: tr("回复加载失败"), Toast.LENGTH_SHORT
                ).show()
            }
            replyLoadingId = null
        }
    }

    LaunchedEffect(key) { load(true) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 10.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    WenkuIconButton(
                        Icons.Default.ArrowBack, tr("返回"),
                        onClick = onDismiss,
                        wenkuSymbol = WenkuSymbol.Back,
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            tr("作品评论"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        val subtitle = listOfNotNull(
                            book.title.takeIf { it.isNotBlank() },
                            sourceName.takeIf { it.isNotBlank() },
                            total.takeIf { it > 0 }?.let { tr("共 $it 条") },
                        ).joinToString(" · ")
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    WenkuIconButton(
                        Icons.Default.Refresh, tr("刷新评论"),
                        onClick = { load(true) },
                        enabled = !loading,
                        wenkuSymbol = WenkuSymbol.Refresh,
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .4f))
                when {
                    loading && items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                            Text(tr("正在加载评论…"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    error != null && items.isEmpty() -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Default.Warning, null, Modifier.size(34.dp), tint = MaterialTheme.colorScheme.error)
                            Text(
                                error.orEmpty(), textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            WenkuTextButton(tr("重试"), { load(true) }, wenkuSymbol = WenkuSymbol.Refresh)
                        }
                    }
                    items.isEmpty() && !loading -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(tr("还没有评论"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                tr("这部作品暂时没有读者评论，稍后再来看看吧"),
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    else -> LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(items, key = { it.id }) { comment ->
                            NovelCommentCard(
                                comment = comment,
                                loadingReplies = replyLoadingId == comment.id,
                                onLoadReplies = { loadReplies(comment) },
                            )
                        }
                        item(key = "comments-footer") {
                            val footerError = error
                            LaunchedEffect(canLoadMore, loadingMore, loading, footerError, items.size) {
                                if (canLoadMore && !loading && !loadingMore && footerError == null) load(false)
                            }
                            when {
                                footerError != null -> Column(
                                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(footerError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                                    WenkuTextButton(tr("重试加载"), { error = null; load(false) }, compact = true, wenkuSymbol = WenkuSymbol.Refresh)
                                }
                                loadingMore -> Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) {
                                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                                }
                                canLoadMore -> Box(Modifier.fillMaxWidth()) {
                                    WenkuTextButton(tr("加载更多评论"), { load(false) }, Modifier.fillMaxWidth(), wenkuSymbol = WenkuSymbol.Down)
                                }
                                else -> Text(
                                    tr("已经到底了"), Modifier.fillMaxWidth().padding(16.dp),
                                    textAlign = TextAlign.Center,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NovelCommentCard(
    comment: NovelComment,
    loadingReplies: Boolean,
    onLoadReplies: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .35f),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CommentAvatar(comment.author, 34.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        comment.author, style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (comment.time.isNotBlank()) {
                        Text(comment.time, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Text(comment.content, style = MaterialTheme.typography.bodyMedium, lineHeight = 23.sp)
            if (comment.replies.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth().padding(start = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    comment.replies.forEach { reply -> CommentReplyRow(reply) }
                }
            }
            val remaining = (comment.replyCount - comment.replies.size).coerceAtLeast(0)
            if (remaining > 0 || !comment.repliesLoaded) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    if (loadingReplies) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        val label = if (comment.replies.isEmpty()) {
                            tr("查看 N 条回复").replace("N", comment.replyCount.toString())
                        } else {
                            tr("加载更多回复（剩余 N 条）").replace("N", remaining.toString())
                        }
                        Text(
                            label,
                            Modifier.clip(RoundedCornerShape(8.dp)).pullOutClickable(onClick = onLoadReplies)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentReplyRow(reply: NovelCommentReply) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CommentAvatar(reply.author, 24.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(reply.author, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!reply.replyTo.isNullOrBlank()) {
                    Text(
                        "回复 @" + reply.replyTo,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                if (reply.time.isNotBlank()) {
                    Text(reply.time, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(reply.content, style = MaterialTheme.typography.bodySmall, lineHeight = 20.sp)
        }
    }
}

@Composable
private fun CommentAvatar(author: String, size: Dp) {
    val initial = author.trim().take(1).ifBlank { "?" }
    Box(
        Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            initial,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            fontWeight = FontWeight.Bold,
            fontSize = if (size >= 30.dp) 14.sp else 11.sp,
        )
    }
}
