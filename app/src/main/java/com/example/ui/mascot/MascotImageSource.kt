package com.example.ui.mascot

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.example.R
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Saki Reader：看板娘图源。
 * 默认使用内置紫发魔女（即图 2 的紫色看板娘）素材，可在设置页一键切换；
 * 也可切换为开源二次元图源（SFW），失败自动回退本地素材。
 */
enum class MascotImageSource(val id: String, val title: String, val subtitle: String) {
    DEFAULT("default", "紫发魔女（本地默认）", "图 2 同款紫色看板娘 · 离线可用"),
    VARIANT("variant", "内置人物看板娘", "透明立绘 · 无背景方框 · 离线可用"),
    WAIFU_PICS("waifu", "waifu.pics（开源）", "随机二次元插画 · SFW"),
    NEKOS_BEST("nekos", "nekos.best（开源）", "随机二次元插画 · SFW"),
    CUSTOM("custom", "自选看板娘", "从开源图库中挑选的看板娘");

    companion object {
        fun of(id: String?): MascotImageSource = when {
            id != null && id.startsWith(VARIANT_PREFIX) -> VARIANT
            else -> entries.firstOrNull { it.id == id } ?: DEFAULT
        }
    }
}

/** 内置人物立绘（透明底 Q 版人物，统一风格、不含方块背景）。 */
data class MascotVariant(val id: String, val title: String, @androidx.annotation.DrawableRes val resId: Int)

const val VARIANT_PREFIX = "variant:"

object MascotVariants {
    val all: List<MascotVariant> = listOf(
        MascotVariant(VARIANT_PREFIX + "twin", "双子魔女", R.drawable.mascot_variant_twin),
        MascotVariant(VARIANT_PREFIX + "sakura", "樱粉魔女", R.drawable.mascot_variant_sakura),
        MascotVariant(VARIANT_PREFIX + "ocean", "星蓝魔女", R.drawable.mascot_variant_ocean),
        MascotVariant(VARIANT_PREFIX + "mint", "薄荷魔女", R.drawable.mascot_variant_mint),
        MascotVariant(VARIANT_PREFIX + "amber", "暖金魔女", R.drawable.mascot_variant_amber),
    )
    fun resFor(id: String?): Int? = all.firstOrNull { it.id == id }?.resId
}

object MascotSourceStore {
    private const val PREFS = "saki_mascot_source"
    private const val KEY = "source"
    private const val KEY_CUSTOM_URL = "custom_url"
    private const val KEY_CUSTOM_NAME = "custom_name"
    private var loaded = false
    private val _source = mutableStateOf("default")
    private val _customUrl = mutableStateOf("")
    private val _customName = mutableStateOf("")
    val source: State<String> get() = _source
    /** 自选看板娘的图片地址（MascotImageSource.CUSTOM 时使用）。 */
    val customUrl: State<String> get() = _customUrl
    val customName: State<String> get() = _customName

    fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _source.value = sp.getString(KEY, "default") ?: "default"
        _customUrl.value = sp.getString(KEY_CUSTOM_URL, "") ?: ""
        _customName.value = sp.getString(KEY_CUSTOM_NAME, "") ?: ""
    }

    fun set(context: Context, id: String) {
        ensureLoaded(context)
        _source.value = id
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, id).apply()
    }

    /** 选中一张自选看板娘并立即启用。 */
    fun setCustom(context: Context, url: String, name: String = "") {
        ensureLoaded(context)
        _source.value = MascotImageSource.CUSTOM.id
        _customUrl.value = url
        _customName.value = name
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, MascotImageSource.CUSTOM.id)
            .putString(KEY_CUSTOM_URL, url)
            .putString(KEY_CUSTOM_NAME, name)
            .apply()
    }
}

/** 从开源图源随机取一张插画 URL；失败返回 null。 */
private suspend fun fetchRandomArtUrl(source: MascotImageSource): String? = withContext(Dispatchers.IO) {
    runCatching {
        val api: String
        when (source) {
            MascotImageSource.WAIFU_PICS -> api = "https://api.waifu.pics/sfw/waifu"
            MascotImageSource.NEKOS_BEST -> api = "https://nekos.best/api/v2/neko"
            else -> return@runCatching null
        }
        val conn = (URL(api).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("User-Agent", "SakiReader/1.0")
        }
        try {
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val url = when (source) {
                MascotImageSource.WAIFU_PICS -> JSONObject(body).optString("url")
                MascotImageSource.NEKOS_BEST ->
                    JSONObject(body).optJSONArray("results")?.optJSONObject(0)?.optString("url").orEmpty()
                else -> ""
            }
            url.takeIf { it.startsWith("http") }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}

/**
 * 看板娘图片：默认本地 drawable；若在设置中选了远程图源，则异步拉取随机图。
 * 拉取失败或加载失败都自动回退到本地素材，保证离线可用。
 */
@Composable
internal fun MascotImage(
    mascotResId: Int,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    val context = LocalContext.current
    MascotSourceStore.ensureLoaded(context)
    val sourceId by MascotSourceStore.source
    val source = MascotImageSource.of(sourceId)
    val customUrl by MascotSourceStore.customUrl

    if (source == MascotImageSource.VARIANT) {
        val resId = MascotVariants.resFor(sourceId) ?: mascotResId
        Image(
            painter = painterResource(resId),
            contentDescription = contentDescription,
            modifier = modifier,
        )
        return
    }
    if (source == MascotImageSource.DEFAULT) {
        Image(
            painter = painterResource(mascotResId),
            contentDescription = contentDescription,
            modifier = modifier,
        )
        return
    }
    if (source == MascotImageSource.CUSTOM) {
        val url = customUrl
        if (!url.isNullOrBlank()) {
            var failed by remember(url) { mutableStateOf(false) }
            if (!failed) {
                AsyncImage(
                    model = url,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Fit,
                    modifier = modifier.clip(RoundedCornerShape(20.dp)),
                    onError = { failed = true },
                )
                return
            }
        }
        Image(
            painter = painterResource(mascotResId),
            contentDescription = contentDescription,
            modifier = modifier,
        )
        return
    }

    var url by remember(source) { mutableStateOf<String?>(null) }
    var failed by remember(source) { mutableStateOf(false) }
    LaunchedEffect(source) {
        url = null
        failed = false
        val fetched = fetchRandomArtUrl(source)
        if (fetched == null) failed = true else url = fetched
    }

    val current = url
    if (current.isNullOrBlank() || failed) {
        Image(
            painter = painterResource(mascotResId),
            contentDescription = contentDescription,
            modifier = modifier,
        )
    } else {
        AsyncImage(
            model = current,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = modifier,
            onError = { failed = true },
        )
    }
}
