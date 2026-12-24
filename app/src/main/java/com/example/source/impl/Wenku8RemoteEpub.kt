package com.example.source.impl

import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.zip.InflaterInputStream

/**
 * EPUB 本质上是 ZIP。Wenku8 的在线目录没有独立 API，客户端需要解析 EPUB 才能得到章节列表；
 * 整本下载动辄 60~100MB，在手机慢网下点进详情必然超时。
 *
 * 这里通过 HTTP Range 只读取 ZIP 末尾中央目录 + 少量 XML 条目（container.xml / OPF / nav），
 * 通常几百 KB 就能拿到完整章节目录；若 CDN 不支持 Range 则回退到整本下载。
 */
internal data class RemoteZipEntry(
    val name: String,
    val method: Int,
    val compressedSize: Long,
    val localHeaderOffset: Long,
)

internal class RemoteZipReader(
    val entries: Map<String, RemoteZipEntry>,
    private val fetchRange: suspend (Long, Long) -> ByteArray,
) {
    private val cache = HashMap<String, ByteArray>()

    suspend fun has(name: String): Boolean = entries.containsKey(name)

    suspend fun readBytes(name: String): ByteArray {
        cache[name]?.let { return it }
        val entry = entries[name] ?: throw IOException("EPUB 缺少条目：$name")
        if (entry.compressedSize <= 0) return ByteArray(0).also { cache[name] = it }
        if (entry.compressedSize > 8 * 1024 * 1024) throw IOException("EPUB 条目过大：$name")
        val header = fetchRange(entry.localHeaderOffset, entry.localHeaderOffset + 29)
        if (header.size < 30 || u32(header, 0) != 0x04034b50L) {
            throw IOException("EPUB 本地文件头损坏：$name")
        }
        val nameLen = u16(header, 26)
        val extraLen = u16(header, 28)
        val dataStart = entry.localHeaderOffset + 30L + nameLen + extraLen
        val data = fetchRange(dataStart, dataStart + entry.compressedSize - 1)
        val plain = when (entry.method) {
            0 -> data
            8 -> InflaterInputStream(ByteArrayInputStream(data)).use { it.readBytes() }
            else -> throw IOException("EPUB 不支持的压缩方式：${entry.method}")
        }
        cache[name] = plain
        return plain
    }

    companion object {
        suspend fun open(
            tail: ByteArray,
            contentRange: String,
            fetchRange: suspend (Long, Long) -> ByteArray,
        ): RemoteZipReader? {
            val total = contentRange.substringAfter('/').toLongOrNull() ?: return null
            val eocdPos = findEocd(tail) ?: return null
            val entryCount = u16(tail, eocdPos + 10)
            val cdSize = u32(tail, eocdPos + 12)
            val cdOffset = u32(tail, eocdPos + 16)
            if (entryCount == 0 || cdSize <= 0 || cdOffset < 0 || cdOffset + cdSize > total) return null

            val tailStart = contentRange.substringAfter("bytes=").substringBefore('-').toLongOrNull() ?: return null
            val cdBytes = if (cdOffset >= tailStart && cdOffset + cdSize <= tailStart + tail.size) {
                tail.copyOfRange((cdOffset - tailStart).toInt(), (cdOffset + cdSize - tailStart).toInt())
            } else {
                if (cdSize > 4 * 1024 * 1024) return null
                fetchRange(cdOffset, cdOffset + cdSize - 1)
            }
            val entries = LinkedHashMap<String, RemoteZipEntry>(entryCount)
            var pos = 0
            while (pos + 46 <= cdBytes.size && entries.size < entryCount) {
                if (u32(cdBytes, pos) != 0x02014b50L) return null
                val method = u16(cdBytes, pos + 10)
                val compressedSize = u32(cdBytes, pos + 20)
                val nameLen = u16(cdBytes, pos + 28)
                val extraLen = u16(cdBytes, pos + 30)
                val commentLen = u16(cdBytes, pos + 32)
                val localOffset = u32(cdBytes, pos + 42)
                val nameEnd = pos + 46 + nameLen
                if (nameEnd > cdBytes.size) return null
                val name = String(cdBytes, pos + 46, nameLen, Charsets.UTF_8)
                entries[name] = RemoteZipEntry(name, method, compressedSize, localOffset)
                pos = nameEnd + extraLen + commentLen
            }
            return RemoteZipReader(entries, fetchRange).takeIf { it.entries.isNotEmpty() }
        }

        private fun findEocd(tail: ByteArray): Int? {
            val min = maxOf(0, tail.size - 65557)
            for (i in tail.size - 22 downTo min) {
                if (u32(tail, i) == 0x06054b50L) return i
            }
            return null
        }

        private fun u16(b: ByteArray, off: Int): Int =
            (b[off].toInt() and 0xff) or ((b[off + 1].toInt() and 0xff) shl 8)

        private fun u32(b: ByteArray, off: Int): Long =
            (u16(b, off).toLong()) or (u16(b, off + 2).toLong() shl 16)
    }
}
