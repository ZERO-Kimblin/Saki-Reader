package com.example.ui.mascot

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.i18n.tr
import com.example.ui.components.AppToast
import com.example.ui.wenku.WenkuPillButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private data class MascotCandidate(val url: String, val tag: String)

/** 从开源 SFW 图库拉取一批候选看板娘（waifu.pics / nekos.best）。 */
private suspend fun fetchMascotGallery(): List<MascotCandidate> = withContext(Dispatchers.IO) {
    val out = LinkedHashMap<String, MascotCandidate>()
    fun get(url: String, body: String? = null): String? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000; readTimeout = 10000
            setRequestProperty("User-Agent", "SakiReader/1.3")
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

    // nekos.best：按分类批量
    listOf("neko" to "猫娘", "waifu" to "二次元", "kitsune" to "狐娘").forEach { (category, label) ->
        get("https://nekos.best/api/v2/$category?amount=8")?.let { text ->
            runCatching {
                val arr = JSONObject(text).optJSONArray("results")
                if (arr != null) for (i in 0 until arr.length()) {
                    val url = arr.optJSONObject(i)?.optString("url").orEmpty()
                    if (url.startsWith("http") && url !in out) out[url] = MascotCandidate(url, "nekos.best · $label")
                }
            }
        }
    }
    // waifu.pics：一次取 24 张
    get("https://api.waifu.pics/many/sfw/waifu", """{"exclude":[]}""")?.let { text ->
        runCatching {
            val arr = JSONObject(text).optJSONArray("files")
            if (arr != null) for (i in 0 until arr.length()) {
                val url = arr.optString(i)
                if (url.startsWith("http") && url !in out) out[url] = MascotCandidate(url, "waifu.pics · SFW")
            }
        }
    }
    out.values.toList()
}

/**
 * 看板娘挑选页：浏览开源 SFW 看板娘图库，点选一张即设为看板娘；
 * 也可一键恢复内置紫发魔女。
 */
@Composable
fun MascotPickerDialog(
    onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var candidates by remember { mutableStateOf<List<MascotCandidate>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(reloadTick) {
        loading = true
        error = null
        val list = runCatching { fetchMascotGallery() }.getOrDefault(emptyList())
        candidates = list
        loading = false
        if (list.isEmpty()) error = tr("图库暂时无法连接，请检查网络后重试")
    }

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
                        Text(tr("挑选看板娘"), fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        Text(
                            tr("来源：waifu.pics / nekos.best 开源 SFW 图库，点选即启用"),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    WenkuPillButton(
                        text = tr("换一批"),
                        onClick = { reloadTick++ },
                        primary = false,
                        enabled = !loading,
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = tr("关闭"))
                    }
                }
                Spacer(Modifier.height(10.dp))
                // 内置紫发魔女快捷入口
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
                        .clickable {
                            MascotSourceStore.set(context, MascotImageSource.DEFAULT.id)
                            AppToast.makeText(context, tr("已切换为紫发魔女看板娘"), Toast.LENGTH_SHORT).show()
                            onDismiss()
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.foundation.Image(
                        painter = androidx.compose.ui.res.painterResource(com.example.R.drawable.mascot_idle),
                        contentDescription = null,
                        modifier = Modifier.size(40.dp),
                    )
                    Spacer(Modifier.size(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tr("内置 · 紫发魔女"), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(
                            tr("离线可用，点一下恢复默认看板娘"),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        tr("使用"),
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                    )
                }
                Spacer(Modifier.height(10.dp))

                when {
                    loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(10.dp))
                            Text(tr("正在从开源图库加载看板娘…"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(error!!, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                            WenkuPillButton(text = tr("重试"), onClick = { reloadTick++ })
                        }
                    }
                    else -> LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 28.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(candidates, key = { it.url }) { cand ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(0.78f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                    .clickable {
                                        MascotSourceStore.setCustom(context, cand.url, cand.tag)
                                        AppToast.makeText(context, tr("已设置为看板娘"), Toast.LENGTH_SHORT).show()
                                        onDismiss()
                                    },
                            ) {
                                AsyncImage(
                                    model = cand.url,
                                    contentDescription = cand.tag,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
