package com.lifeskill.app.data

import com.lifeskill.app.ai.ModelSettings
import com.lifeskill.app.model.ImageCredit
import com.lifeskill.app.model.RuleViolation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import java.net.URI
import java.util.concurrent.TimeUnit

private const val PREVIEW_HOST = "search-image.deepseeksvc.com"

internal fun imageCandidates(results: JSONArray, now: Long): List<ImageCredit> =
    (0 until results.length()).mapNotNull { index ->
        val item = results.optJSONObject(index) ?: return@mapNotNull null
        val source = item.optString("url")
        val uri = runCatching { URI(source) }.getOrNull() ?: return@mapNotNull null
        if (uri.scheme != "https" || uri.host.isNullOrBlank() || uri.userInfo != null ||
            uri.port != -1 || source.length > 2048 || '\\' in source) return@mapNotNull null
        val image = item.optJSONObject("image") ?: return@mapNotNull null
        // 只取服务商代理的预览，不向结果网页或原图站点发送请求和密钥。
        val preview = image.optString("thumbnail_url").verifiedUrl(PREVIEW_HOST)
            ?: image.optString("url").verifiedUrl(PREVIEW_HOST) ?: return@mapNotNull null
        val title = item.optString("title").filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }.trim().take(100)
        ImageCredit(title.ifBlank { uri.host }, source, "", "授权未核实", null,
            preview, now + TimeUnit.DAYS.toMillis(7))
    }.distinctBy { it.sourceUrl }.distinctBy { it.previewUrl }.take(3)

internal fun fetchPreview(url: String): ByteArray? {
    val verified = url.verifiedUrl(PREVIEW_HOST) ?: return null
    val bytes = readLessonResource(verified, 2 * 1024 * 1024) ?: return null
    return runCatching {
        val bitmap = attachmentBitmap(bytes, 960) ?: return null
        try {
            if (minOf(bitmap.width, bitmap.height) < 80) null else bitmap.toJpeg()
        } finally {
            bitmap.recycle()
        }
    }.getOrNull()
}

internal suspend fun AiUsageRepository.findImages(
    query: String, settings: ModelSettings, target: UsageTarget,
): List<LessonImage> = coroutineScope {
    val now = System.currentTimeMillis()
    val result = try {
        search(settings, query, target, images = true)
    } catch (_: RuleViolation) {
        return@coroutineScope emptyList()
    }
    imageCandidates(result.results, now).map { credit ->
        async(Dispatchers.IO) {
            fetchPreview(checkNotNull(credit.previewUrl))?.let { LessonImage(credit, it) }
        }
    }.awaitAll().filterNotNull()
}
