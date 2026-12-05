package com.jumlo.app.data.media

import com.jumlo.app.core.media.MediaAsset
import com.jumlo.app.core.media.MediaCatalog
import com.jumlo.app.core.media.MediaFormat
import com.jumlo.app.core.media.MediaMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Low-latency native HTTPS metadata probe for high-traffic platforms.
 * Avoids cold-booting embedded Python / QuickJS for standard links while preserving
 * exact format IDs so downstream downloads continue through the verified runtime.
 */
internal object FastMediaExtractor {
    private val YOUTUBE_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
    private val CODECS_PARAM_REGEX = Regex("""codecs\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE)
    private const val INNERTUBE_PLAYER_URL = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
    private const val ANDROID_VR_UA =
        "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun extractYouTubeVideoId(url: String): String? {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val isYoutube = host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com") ||
            host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com")
        if (!isYoutube) return null

        val segments = uri.rawPath.orEmpty().trim('/').split('/').filter { it.isNotEmpty() }
        val candidate = when {
            host == "youtu.be" -> segments.firstOrNull()
            segments.firstOrNull() in setOf("shorts", "embed", "live", "v") -> segments.getOrNull(1)
            else -> queryParam(uri.rawQuery, "v")
        } ?: return null

        return candidate.takeIf { YOUTUBE_ID_REGEX.matches(it) }
    }

    fun inspectYouTube(url: String, client: OkHttpClient, check: () -> Unit): MediaAsset? {
        val videoId = extractYouTubeVideoId(url) ?: return null
        check()

        val payloadJson = JsonObject(
            mapOf(
                "videoId" to JsonPrimitive(videoId),
                "contentCheckOk" to JsonPrimitive(true),
                "racyCheckOk" to JsonPrimitive(true),
                "context" to JsonObject(
                    mapOf(
                        "client" to JsonObject(
                            mapOf(
                                "clientName" to JsonPrimitive("ANDROID_VR"),
                                "clientVersion" to JsonPrimitive("1.60.19"),
                                "deviceMake" to JsonPrimitive("Oculus"),
                                "deviceModel" to JsonPrimitive("Quest 3"),
                                "androidSdkVersion" to JsonPrimitive(32),
                                "osName" to JsonPrimitive("Android"),
                                "osVersion" to JsonPrimitive("12L"),
                                "hl" to JsonPrimitive("en"),
                                "gl" to JsonPrimitive("US")
                            )
                        )
                    )
                )
            )
        ).toString()

        val fastClient = client.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build()

        val req = Request.Builder()
            .url(INNERTUBE_PLAYER_URL)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("User-Agent", ANDROID_VR_UA)
            .header("X-YouTube-Client-Name", "28")
            .header("X-YouTube-Client-Version", "1.60.19")
            .post(payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val body = try {
            fastClient.executeCancellable(req, check, 8_000L).use { resp ->
                if (resp.code !in 200..299) return null
                val raw = resp.body?.byteStream() ?: return null
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                    check()
                    val n = raw.read(buf)
                    if (n < 0) break
                    if (out.size() + n > 4 * 1024 * 1024) return null
                    out.write(buf, 0, n)
                }
                out.toString(StandardCharsets.UTF_8.name())
            }
        } catch (cancel: java.util.concurrent.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return null
        }

        val asset = parseYouTubeInnerTube(body, videoId) ?: return null
        val hasChoices = MediaCatalog.choices(asset, MediaMode.VIDEO).isNotEmpty() ||
            MediaCatalog.choices(asset, MediaMode.AUDIO).isNotEmpty()
        return asset.takeIf { hasChoices }
    }

    internal fun parseYouTubeInnerTube(payload: String, fallbackId: String): MediaAsset? {
        val root = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return null
        val status = (root["playabilityStatus"] as? JsonObject)?.get("status")?.jsonPrimitive?.contentOrNull.orEmpty()
        if (!status.equals("OK", ignoreCase = true)) return null

        val details = root["videoDetails"] as? JsonObject ?: return null
        if (details["isLiveContent"]?.jsonPrimitive?.booleanOrNull == true) return null

        val streaming = root["streamingData"] as? JsonObject ?: return null
        val formats = mutableListOf<MediaFormat>()
        collectInnerTubeFormats(streaming["formats"] as? JsonArray, muxed = true, out = formats)
        collectInnerTubeFormats(streaming["adaptiveFormats"] as? JsonArray, muxed = false, out = formats)
        if (formats.isEmpty()) return null

        val videoId = details["videoId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: fallbackId
        val title = details["title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() } ?: "YouTube video"
        val duration = details["lengthSeconds"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
            ?.takeIf { it.isFinite() && it >= 0 }
        val uploader = details["author"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
        val thumbs = (details["thumbnail"] as? JsonObject)?.get("thumbnails") as? JsonArray
        val thumb = pickBestThumbnail(thumbs)

        return MediaAsset(
            id = videoId,
            extractor = "Youtube",
            title = title,
            durationSeconds = duration,
            formats = formats,
            uploader = uploader,
            thumbnailUrl = thumb
        )
    }

    private fun collectInnerTubeFormats(array: JsonArray?, muxed: Boolean, out: MutableList<MediaFormat>) {
        if (array == null) return
        for (element in array) {
            val item = element as? JsonObject ?: continue
            val itag = item["itag"]?.jsonPrimitive?.intOrNull ?: continue
            if (itag <= 0) continue
            val directUrl = item["url"]?.jsonPrimitive?.contentOrNull ?: continue
            if (!directUrl.startsWith("https://")) continue

            val mimeType = item["mimeType"]?.jsonPrimitive?.contentOrNull?.lowercase(Locale.ROOT) ?: continue
            val baseMime = mimeType.substringBefore(';').trim()
            val isVideo = baseMime.startsWith("video/")
            val isAudio = baseMime.startsWith("audio/")
            if (!isVideo && !isAudio) continue

            val ext = when (baseMime.substringAfter('/')) {
                "mp4" -> if (isAudio) "m4a" else "mp4"
                "webm" -> "webm"
                "3gpp" -> "3gp"
                else -> continue
            }

            val codecsRaw = CODECS_PARAM_REGEX.find(mimeType)?.groupValues?.getOrNull(1).orEmpty()
            val codecParts = codecsRaw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val vCodec = if (isVideo) codecParts.firstOrNull() ?: "h264" else "none"
            val aCodec = when {
                isAudio -> codecParts.firstOrNull() ?: "mp4a"
                muxed -> codecParts.getOrNull(1) ?: "mp4a"
                else -> "none"
            }

            val width = item["width"]?.jsonPrimitive?.intOrNull?.takeIf { it > 0 }
            val height = item["height"]?.jsonPrimitive?.intOrNull?.takeIf { it > 0 }
            val fps = item["fps"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() && it > 0.0 }
            val rawBitrate = item["averageBitrate"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() && it > 0.0 }
                ?: item["bitrate"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() && it > 0.0 }
            val kbps = rawBitrate?.let { it / 1000.0 }
            val bytes = item["contentLength"]?.jsonPrimitive?.let { p -> p.longOrNull ?: p.contentOrNull?.toLongOrNull() }
                ?.takeIf { it > 0L }
            val language = (item["audioTrack"] as? JsonObject)?.get("id")?.jsonPrimitive?.contentOrNull
                ?.substringBefore('.')?.takeIf { it.isNotBlank() }

            out += MediaFormat(
                id = itag.toString(),
                extension = ext,
                videoCodec = vCodec,
                audioCodec = aCodec,
                width = width,
                height = height,
                fps = fps,
                bitrateKbps = if (isVideo) kbps else null,
                audioBitrateKbps = if (isAudio) kbps else null,
                bytes = bytes,
                protocol = "https",
                language = language,
                drm = false
            )
        }
    }

    private fun pickBestThumbnail(array: JsonArray?): String? {
        if (array == null) return null
        var bestUrl: String? = null
        var bestWidth = -1
        for (element in array) {
            val item = element as? JsonObject ?: continue
            val u = item["url"]?.jsonPrimitive?.contentOrNull?.trim() ?: continue
            if (!u.startsWith("https://")) continue
            val w = item["width"]?.jsonPrimitive?.intOrNull ?: 0
            if (w >= bestWidth) {
                bestWidth = w
                bestUrl = u
            }
        }
        return bestUrl
    }

    private fun queryParam(rawQuery: String?, key: String): String? {
        if (rawQuery.isNullOrBlank()) return null
        for (part in rawQuery.split('&')) {
            val eq = part.indexOf('=')
            val k = if (eq >= 0) part.substring(0, eq) else part
            if (k == key && eq >= 0) {
                return runCatching { URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8.name()) }.getOrNull()
            }
        }
        return null
    }
}
