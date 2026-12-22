package com.example.ui.mascot

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.i18n.tr
import com.example.ui.components.AppToast
import com.example.ui.wenku.WenkuPillButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private data class MascotCandidate(val url: String, val tag: String)

/** 只从人物主题的 SFW 图库分类拉取候选（猫娘 / 二次元少女 / 狐娘），不混入风景或杂物图。 */
private suspend fun fetchMascotGallery(): List<MascotCandidate> = withContext(Dispatchers.IO) {
    val out = LinkedHashMap<String, MascotCandidate>()
    fun get(url: String, body: String? = null): String? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000; readTimeout = 10000
            setRequestProperty("User-Agent", "SakiReader/1.4")
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                outputStream.use { it.write(body.toByteArray()) }
            }
        }
        try {
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally { conn.disconnect() }
    }.getOrNull()

    listOf("neko" to "猫娘", "waifu" to "二次元少女", "kitsune" to "狐娘").forEach { (category, label) ->
        get("https://nekos.best/api/v2/$category?amount=9")?.let { text ->
            runCatching {
                val arr = JSONObject(text).optJSONArray("results")
                if (arr != null) for (i in 0 until arr.length()) {
                    val url = arr.optJSONObject(i)?.optString("url").orEmpty()
                    if (url.startsWith("http") && url !in out) out[url] = MascotCandidate(url, "nekos.best · $label")
                }
            }
        }
    }
    get("https://api.waifu.pics/many/sfw/waifu", """{"exclude":[]}""")?.let { text ->
        runCatching {
            val arr = JSONObject(text).optJSONArray("files")
            if (arr != null) for (i in 0 until arr.length()) {
                val url = arr.optString(i)
                if (url.startsWith("http") && url !in out) out[url] = MascotCandidate(url, "waifu.pics · 人物")
            }
        }
    }
    out.values.toList()
}

/**
 * 看板娘挑选页：
 * - 内置人物立绘（透明底人物剪影，不含方块背景，离线可用）；
 * - 开源人物图库（仅人物主题；加载失败/空白图片自动剔除，不出现灰色方块占位）。
 */
@Composable
fun MascotPickerDialog(
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    MascotSourceStore.ensureLoaded(context)
    val selectedId by MascotSourceStore.source
    var candidates by remember { mutableStateOf<List<MascotCandidate>>(emptyList()) }
    var failedUrls by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }
    var reloadTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(reloadTick) {
        loading = true
        failedUrls = emptySet()
        val list = runCatching { fetchMascotGallery() }.getOrDefault(emptyList())
        candidates = list
        loading = false
    }
    val visibleOnline = remember(candidates, failedUrls) { candidates.filter { it.url !in failedUrls } }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
            shape = RoundedCornerShape(0.dp),
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tr("挑选看板娘"), fontWeight = FontWeight.Bold, fontSize = 22.sp)
                        Text(
                            tr("只保留人物主题 · 透明人物立绘，不要方块图片"),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    WenkuPillButton(
                        text = tr("换一批"),
                        onClick = { reloadTick++ },
                        primary = false,
                        enabled = !loading && candidates.isNotEmpty(),
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = tr("关闭"))
                    }
                }
                Spacer(Modifier.height(10.dp))

                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 28.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(span = { GridItemSpan(3) }) {
                        SectionTitle(tr("内置人物立绘"), tr("透明底人物立绘 · 离线可用 · 点击即切换"))
                    }

                    // 默认紫发魔女（透明人物立绘）
                    item(key = "builtin-default") {
                        BuiltinMascotTile(
                            resId = R.drawable.mascot_idle,
                            title = tr("紫发魔女"),
                            subtitle = tr("默认"),
                            selected = selectedId == MascotImageSource.DEFAULT.id,
                            onClick = {
                                MascotSourceStore.set(context, MascotImageSource.DEFAULT.id)
                                AppToast.makeText(context, tr("已切换为紫发魔女看板娘"), Toast.LENGTH_SHORT).show()
                                onDismiss()
                            },
                        )
                    }
                    items(MascotVariants.all, key = { it.id }) { variant ->
                        BuiltinMascotTile(
                            resId = variant.resId,
                            title = variant.title,
                            subtitle = tr("人物立绘"),
                            selected = selectedId == variant.id,
                            onClick = {
                                MascotSourceStore.set(context, variant.id)
                                AppToast.makeText(context, tr("已切换为") + variant.title, Toast.LENGTH_SHORT).show()
                                onDismiss()
                            },
                        )
                    }

                    item(span = { GridItemSpan(3) }) {
                        SectionTitle(
                            tr("开源人物图库"),
                            if (loading) tr("正在从人物图库加载…") else tr("仅人物主题 · 加载失败的图片会自动隐藏"),
                        )
                    }

                    if (loading) {
                        items(6) { index ->
                            Box(
                                Modifier.fillMaxWidth().aspectRatio(0.78f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (index == 1) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                            }
                        }
                    } else if (visibleOnline.isEmpty()) {
                        item(span = { GridItemSpan(3) }) {
                            Column(
                                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    tr("人物图库暂时无法连接，可直接使用上面的内置人物立绘"),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                                WenkuPillButton(text = tr("重试"), onClick = { reloadTick++ }, primary = false)
                            }
                        }
                    } else {
                        items(visibleOnline, key = { it.url }) { cand ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(0.78f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        MascotSourceStore.setCustom(context, cand.url, cand.tag)
                                        AppToast.makeText(context, tr("已设置为看板娘"), Toast.LENGTH_SHORT).show()
                                        onDismiss()
                                    },
                            ) {
                                AsyncImage(
                                    model = ImageRequest.Builder(context)
                                        .data(cand.url)
                                        .crossfade(true)
                                        .build(),
                                    contentDescription = cand.tag,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                    onError = { failedUrls = failedUrls + cand.url },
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
private fun SectionTitle(title: String, subtitle: String) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 人物立绘磁贴：不画方块背景，人物直接浮在页面上；选中时用描边与主色标签提示。 */
@Composable
private fun BuiltinMascotTile(
    resId: Int,
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val primary = MaterialTheme.colorScheme.primary
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .then(
                if (selected) Modifier.border(1.5.dp, primary, RoundedCornerShape(16.dp)) else Modifier
            )
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Image(
            painter = painterResource(resId),
            contentDescription = title,
            contentScale = ContentScale.Fit,
            modifier = Modifier.height(118.dp).fillMaxWidth(),
        )
        Text(
            title,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            if (selected) tr("使用中") else subtitle,
            fontSize = 10.sp,
            color = if (selected) primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}
