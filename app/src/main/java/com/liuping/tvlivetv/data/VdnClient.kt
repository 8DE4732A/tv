package com.liuping.tvlivetv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.random.Random

data class StreamInfo(
    val channel: Channel,
    val primaryUrl: String,
    val backupUrl: String?
)

sealed class StreamResult {
    data class Success(val stream: StreamInfo) : StreamResult()
    data class Failure(val message: String) : StreamResult()
}

/**
 * 调用 CCTV 的 VDN 直播调度接口，返回可直接交给 ExoPlayer 的 HLS 地址。
 *
 * 实测要点：
 *  - 新接口为 vdnx v3，不需要登录，也不需要 Referer。
 *  - auth-key = ts-rand-md5(channel + ts + rand + salt).lowercase()
 *  - pdrm=1 请求 DRM 封装流；当前返回的 hls_cdrm 为 H.264/AAC 明文 TS。
 */
class VdnClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    suspend fun resolve(channel: Channel): StreamResult = withContext(Dispatchers.IO) {
        var lastError = "取流失败"
        for (host in HOSTS) {
            try {
                when (val result = request(host, channel)) {
                    is StreamResult.Success -> return@withContext result
                    is StreamResult.Failure -> lastError = result.message
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                lastError = t.message ?: "网络连接失败"
            }
        }
        StreamResult.Failure(lastError)
    }

    private fun request(host: String, channel: Channel): StreamResult {
        val ts = System.currentTimeMillis()
        val rand = Random.nextInt(100, 301)
        val sign = md5("${channel.id}$ts$rand$SALT").lowercase()
        val url = "$host?channel=${channel.id}&vn=1&pdrm=1&uid=&hbss=$ts"

        val request = Request.Builder()
            .url(url)
            .header("auth-key", "$ts-$rand-$sign")
            .header("Origin", "https://tv.cctv.com")
            .header("Referer", "https://tv.cctv.com/live/${channel.id}/")
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
            .build()

        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                return@use StreamResult.Failure("取流接口 HTTP ${response.code}")
            }

            val body = response.body?.string().orEmpty()
            if (body.isBlank()) {
                return@use StreamResult.Failure("取流接口返回为空")
            }

            val json = JSONObject(body)
            if (json.optString("ack") != "yes") {
                return@use StreamResult.Failure(
                    json.optString("tip_msg").ifBlank { "该频道暂时无法播放" }
                )
            }
            if (json.optString("play") != "1") {
                return@use StreamResult.Failure(
                    json.optString("tip_msg").ifBlank { "该频道当前时段不可播放" }
                )
            }

            val primary = firstUrl(json.optJSONObject("manifest"))
            val backup = firstUrl(json.optJSONObject("backup"))
            if (primary.isBlank() && backup.isBlank()) {
                return@use StreamResult.Failure("没有可用的直播流地址")
            }

            val primaryUrl = primary.ifBlank { backup }
            val backupUrl = backup.takeIf { it.isNotBlank() && it != primaryUrl }
            StreamResult.Success(
                StreamInfo(
                    channel = channel,
                    primaryUrl = primaryUrl,
                    backupUrl = backupUrl
                )
            )
        }
    }

    private fun firstUrl(obj: JSONObject?): String {
        if (obj == null) return ""
        // 优先 H.264：兼容性最好；AV1 仅在部分 TV 芯片上可硬解。
        return listOf("hls_cdrm", "hls_nd", "hls_cdrm_av1")
            .asSequence()
            .map { obj.optString(it) }
            .firstOrNull { it.startsWith("http") }
            .orEmpty()
    }

    companion object {
        private const val SALT = "a4220a71b31746908fa3e7fdd7a6852a"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 11; Android TV) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private val HOSTS = listOf(
            "https://vdnx.live.cntv.cn/api/v3/vdn/live",
            "https://vdnxbk.live.cntv.cn/api/v3/vdn/live"
        )

        private fun md5(input: String): String {
            val bytes = MessageDigest.getInstance("MD5")
                .digest(input.toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
    }
}
