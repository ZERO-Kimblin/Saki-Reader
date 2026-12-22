package com.example.source

/** 作品评论区数据模型（轻书架 SignalR 评论 / Novelia 论坛公开评论）。 */
data class NovelCommentReply(
    val id: String,
    val author: String,
    val content: String,
    val time: String = "",
    val replyTo: String? = null,
    val avatar: String? = null,
)

data class NovelComment(
    val id: String,
    val author: String,
    val content: String,
    val time: String = "",
    val avatar: String? = null,
    val replyCount: Int = 0,
    val replies: List<NovelCommentReply> = emptyList(),
    val repliesLoaded: Boolean = true,
)

data class NovelCommentPage(
    val page: Int = 1,
    val totalPages: Int = 1,
    val total: Int = 0,
    val items: List<NovelComment> = emptyList(),
    val canLoadMore: Boolean = false,
)

/** 把 ISO 时间（2026-12-01T02:11:55.991412Z）压缩为可读的 yyyy-MM-dd HH:mm。 */
fun formatNovelCommentTime(raw: String): String {
    val s = raw.trim()
    if (s.length >= 16 && s[4] == '-' && s[7] == '-' && s[10] == 'T') {
        return s.substring(0, 10) + " " + s.substring(11, 16)
    }
    return s.take(16)
}
