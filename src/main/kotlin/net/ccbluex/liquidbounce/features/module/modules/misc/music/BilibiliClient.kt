package net.ccbluex.liquidbounce.features.module.modules.misc.music

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.LinkedHashMap
import java.util.TreeMap
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/** Public Bilibili video search and audio-only DASH playback; no account cookie is requested or stored. */
object BilibiliClient {
    private const val API = "https://api.bilibili.com"
    private const val WEB = "https://www.bilibili.com"
    private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Safari/537.36"
    private const val MAX_VIDEO_DURATION_MS = 30L * 60L * 1000L
    private const val MAX_JSON_RESPONSE_BYTES = 8 * 1024 * 1024

    private val WBI_MIXIN_INDEX = intArrayOf(
        46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
        27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
        37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4,
        22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52,
    )

    @Volatile private var guestCookie = ""
    @Volatile private var guestCookieExpiresAt = 0L
    @Volatile private var wbiMixinKey = ""
    @Volatile private var wbiMixinKeyExpiresAt = 0L

    data class SubtitleTrackInfo(
        val lan: String,
        val lanDoc: String,
        val isAi: Boolean,
    ) {
        fun shortLabel(): String {
            val base = lanDoc.trim()
            if (base.isNotEmpty()) {
                return base
                    .replace("（自动生成）", "(AI)")
                    .replace("(自动生成)", "(AI)")
                    .replace("（自動生成）", "(AI)")
            }
            return if (isAi && !lan.startsWith("ai-", ignoreCase = true)) "AI-$lan" else lan
        }
    }

    data class SubtitlePayload(
        val lines: List<LyricLine>,
        val tracks: List<SubtitleTrackInfo>,
        val activeLan: String,
    )

    private data class VideoAudioInfo(val aid: Long, val cid: Long, val durationMs: Long, val viewSubtitles: List<SubtitleTrack> = emptyList())
    private data class AudioRepresentation(val url: String, val backupUrls: List<String>, val bandwidth: Long)
    private data class SubtitleTrack(val lan: String, val lanDoc: String, val url: String, val isAi: Boolean, val aiStatus: Int)

    private fun string(obj: JsonObject?, key: String): String = runCatching {
        val value = obj?.get(key) ?: return ""
        if (value.isJsonNull || !value.isJsonPrimitive) "" else value.asString
    }.getOrDefault("")

    private fun number(obj: JsonObject?, key: String): Long = runCatching {
        val value = obj?.get(key) ?: return 0L
        if (value.isJsonNull || !value.isJsonPrimitive) 0L else value.asLong
    }.getOrDefault(0L)

    private fun objectAt(obj: JsonObject?, key: String): JsonObject? = runCatching {
        obj?.get(key)?.takeIf { it.isJsonObject }?.asJsonObject
    }.getOrNull()

    private fun arrayAt(obj: JsonObject?, key: String): JsonArray? = runCatching {
        obj?.get(key)?.takeIf { it.isJsonArray }?.asJsonArray
    }.getOrNull()

    /** Search public video results only; the Bilibili audio-catalog endpoint is never queried. */
    fun search(keyword: String, limit: Int): List<Song> {
        val term = keyword.trim()
        if (term.isEmpty() || limit <= 0) return emptyList()

        val params = linkedMapOf(
            "search_type" to "video",
            "keyword" to term,
            "page" to "1",
            "page_size" to limit.coerceIn(1, 30).toString(),
            "order" to "totalrank",
        )
        val root = getJson("$API/x/web-interface/search/type?${query(params)}", "$WEB/")
        requireCodeZero(root, "B站公开视频搜索")
        val data = objectAt(root, "data") ?: throw IOException("B站搜索没有返回数据")
        if (data.has("v_voucher") && !data.get("v_voucher").isJsonNull) {
            throw IOException("B站搜索暂时需要额外验证，请稍后重试")
        }

        val result = arrayAt(data, "result") ?: return emptyList()
        val songs = ArrayList<Song>()
        for (element in result) {
            if (!element.isJsonObject || songs.size >= limit) continue
            val item = element.asJsonObject
            if (string(item, "type").isNotEmpty() && string(item, "type") != "video") continue

            val aid = number(item, "aid").takeIf { it > 0L } ?: number(item, "id")
            val bvid = string(item, "bvid")
            val title = cleanTitle(string(item, "title"))
            if (aid <= 0L || bvid.length !in 10..16 || !bvid.startsWith("BV") || title.isEmpty()) continue

            val duration = durationMs(item.get("duration"))
            // Avoid turning obvious multi-song compilations into enormous single downloads.
            if (duration > MAX_VIDEO_DURATION_MS) continue
            val artist = cleanTitle(string(item, "author").ifEmpty { string(item, "uname") })
            val cover = secureImage(string(item, "pic").ifEmpty { string(item, "cover") })
            songs.add(
                Song(
                    aid, title, artist, string(item, "typename"), cover, duration,
                    MusicProvider.BILIBILI, bvid, "",
                ),
            )
        }
        return songs
    }

    /** Resolves only a DASH audio representation. No video URL or progressive durl is used. */
    fun stream(song: Song): NeteaseClient.Stream {
        require(song.provider == MusicProvider.BILIBILI) { "歌曲不是 B 站来源" }
        val bvid = song.providerHash
        if (!bvid.startsWith("BV") || bvid.length !in 10..16) throw IOException("B站视频标识无效")

        val detail = videoAudioInfo(song, bvid)
        if (detail.cid <= 0L) throw IOException("B站视频没有可播放分 P")

        val params = linkedMapOf(
            "bvid" to bvid,
            "cid" to detail.cid.toString(),
            "qn" to "16",
            "fnval" to "16", // DASH: audio and video are separate; this player reads only dash.audio[].
            "fnver" to "0",
            "fourk" to "0",
            "otype" to "json",
        )
        val root = getJson("$API/x/player/playurl?${query(params)}", "$WEB/video/$bvid")
        requireCodeZero(root, "B站 DASH 音频解析")
        val data = objectAt(root, "data") ?: throw IOException("B站未返回 DASH 音频信息")
        val dash = objectAt(data, "dash") ?: throw IOException("B站没有提供 DASH 音频流")
        val audioTracks = arrayAt(dash, "audio") ?: throw IOException("B站没有提供 DASH 音频流")

        val representations = ArrayList<AudioRepresentation>()
        for (element in audioTracks) {
            if (!element.isJsonObject) continue
            val item = element.asJsonObject
            val mime = string(item, "mimeType").ifEmpty { string(item, "mime_type") }.lowercase()
            val codec = string(item, "codecs").lowercase()
            if (mime != "audio/mp4" && !mime.startsWith("audio/")) continue
            if (codec.isNotEmpty() && !codec.startsWith("mp4a.")) continue

            // The primary URL and backups all come from dash.audio[]. Only .m4s audio is accepted.
            val safeUrls = audioUrlCandidates(item).mapNotNull { candidate ->
                runCatching { validateDashAudioUrl(candidate) }.getOrNull()
            }.distinct()
            if (safeUrls.isNotEmpty()) {
                representations.add(AudioRepresentation(safeUrls.first(), safeUrls.drop(1), number(item, "bandwidth")))
            }
        }
        val selected = representations.maxByOrNull { it.bandwidth }
            ?: throw IOException("B站没有可用的 AAC 音频 .m4s 流")

        val duration = number(data, "timelength").takeIf { it > 0L }
            ?: detail.durationMs.takeIf { it > 0L }
            ?: song.durationMs
        return NeteaseClient.Stream(selected.url, duration, backupUrls = selected.backupUrls)
    }

    /**
     * Fetches Bilibili video subtitles (both uploader CC subtitles and Bilibili AI subtitles such as `ai-zh`, `ai-en`, `ai-ja`).
     * Merges tracks across `/x/web-interface/view`, `/x/v2/dm/view`, `/x/player/v2`, and WBI-signed `/x/player/wbi/v2`,
     * returning both the full available track list and the parsed [LyricLine]s for the selected language/track.
     */
    fun subtitlesPayload(
        song: Song,
        preferredLang: String = "auto",
        dualSubtitle: Boolean = true,
        explicitTrackLan: String = "",
    ): SubtitlePayload {
        if (song.provider != MusicProvider.BILIBILI) return SubtitlePayload(emptyList(), emptyList(), "")
        val bvid = song.providerHash
        if (!bvid.startsWith("BV") || bvid.length !in 10..16) return SubtitlePayload(emptyList(), emptyList(), "")

        val detail = runCatching { videoAudioInfo(song, bvid, needSubtitles = true) }.getOrNull()
            ?: return SubtitlePayload(emptyList(), emptyList(), "")
        if (detail.cid <= 0L) return SubtitlePayload(emptyList(), emptyList(), "")
        val aid = detail.aid.takeIf { it > 0L } ?: song.id.takeIf { it > 0L } ?: 0L
        val referer = "$WEB/video/$bvid"

        val tracks = ArrayList<SubtitleTrack>()
        tracks.addAll(detail.viewSubtitles)

        // 1) Unauthenticated AI + CC subtitle channel (x/v2/dm/view)
        if (aid > 0L) {
            runCatching {
                val dmRoot = getJson("$API/x/v2/dm/view?aid=$aid&oid=${detail.cid}&type=1", referer)
                if (number(dmRoot, "code") == 0L) {
                    val subtitleObj = objectAt(objectAt(dmRoot, "data"), "subtitle")
                    tracks.addAll(parseSubtitleTracks(arrayAt(subtitleObj, "subtitles"), detail.cid, enforceAiCid = false))
                }
            }
        }

        // 2) WBI-signed /x/player/wbi/v2 (returns full CC + AI track list with lan & lan_doc)
        runCatching {
            val wbiParams = linkedMapOf("bvid" to bvid, "cid" to detail.cid.toString())
            val signedQuery = signWbiQuery(wbiParams)
            val playerRoot = getJson("$API/x/player/wbi/v2?$signedQuery", referer)
            if (number(playerRoot, "code") == 0L) {
                val subtitleObj = objectAt(objectAt(playerRoot, "data"), "subtitle")
                tracks.addAll(parseSubtitleTracks(arrayAt(subtitleObj, "subtitles"), detail.cid, enforceAiCid = false))
            }
        }

        // 3) Legacy /x/player/v2 fallback
        if (tracks.isEmpty()) {
            runCatching {
                val legacyRoot = getJson("$API/x/player/v2?bvid=${encode(bvid)}&cid=${detail.cid}", referer)
                if (number(legacyRoot, "code") == 0L) {
                    val subtitleObj = objectAt(objectAt(legacyRoot, "data"), "subtitle")
                    tracks.addAll(parseSubtitleTracks(arrayAt(subtitleObj, "subtitles"), detail.cid, enforceAiCid = false))
                }
            }
        }

        val unique = tracks
            .groupBy { it.lan.lowercase() to it.isAi }
            .values
            .map { group -> group.maxByOrNull { (if (it.lanDoc.isNotBlank()) 2 else 0) + (if (it.aiStatus >= 2) 1 else 0) }!! }
            .sortedWith(compareBy<SubtitleTrack>({ if (it.isAi) 1 else 0 }, { it.lan.lowercase() }))
        val trackInfos = unique.map { SubtitleTrackInfo(it.lan, it.lanDoc, it.isAi) }
        if (unique.isEmpty()) return SubtitlePayload(emptyList(), emptyList(), "")

        val prefNorm = preferredLang.trim().lowercase()
        if (prefNorm == "off" || prefNorm == "none") {
            return SubtitlePayload(emptyList(), trackInfos, "off")
        }

        val effectivePref = explicitTrackLan.trim().ifEmpty { preferredLang }
        val ordered = unique.sortedWith(compareBy<SubtitleTrack> { subtitlePriority(it, effectivePref) })
        var primaryTrack = ordered.first()
        var primaryCues = runCatching { downloadSubtitleJson(primaryTrack.url, referer) }.getOrDefault(emptyList())
        if (primaryCues.isEmpty()) {
            for (fallbackTrack in ordered.drop(1)) {
                val cues = runCatching { downloadSubtitleJson(fallbackTrack.url, referer) }.getOrDefault(emptyList())
                if (cues.isNotEmpty()) {
                    primaryTrack = fallbackTrack
                    primaryCues = cues
                    break
                }
            }
            if (primaryCues.isEmpty()) return SubtitlePayload(emptyList(), trackInfos, "")
        }

        val translationCues = if (dualSubtitle && !isChineseLan(primaryTrack.lan)) {
            val zhTrack = ordered.firstOrNull { it !== primaryTrack && isChineseLan(it.lan) }
            if (zhTrack != null) runCatching { downloadSubtitleJson(zhTrack.url, referer) }.getOrDefault(emptyList())
            else emptyList()
        } else {
            emptyList()
        }

        return SubtitlePayload(
            lines = LyricsParser.fromTimedCaptions(primaryCues, translationCues),
            tracks = trackInfos,
            activeLan = primaryTrack.lan,
        )
    }

    fun subtitles(song: Song, preferredLang: String = "auto"): List<LyricLine> =
        subtitlesPayload(song, preferredLang, dualSubtitle = true).lines

    private fun parseSubtitleTracks(array: JsonArray?, cid: Long, enforceAiCid: Boolean): List<SubtitleTrack> {
        if (array == null || array.size() == 0) return emptyList()
        val out = ArrayList<SubtitleTrack>()
        for (element in array) {
            if (!element.isJsonObject) continue
            val item = element.asJsonObject
            val rawUrl = string(item, "subtitle_url").trim()
            if (rawUrl.isEmpty()) continue
            val lan = string(item, "lan").trim()
            val lanDoc = string(item, "lan_doc").trim()
            val type = number(item, "type")
            val isAi = type == 1L || lan.startsWith("ai-", ignoreCase = true)
            val aiStatus = if (item.has("ai_status") && !item.get("ai_status").isJsonNull) number(item, "ai_status").toInt() else 2
            // Skip AI tracks that are not yet generated (0 = none, 1 = generating, 2 = ready).
            if (isAi && aiStatus in 0..1) continue

            val safeUrl = runCatching { validateSubtitleUrl(rawUrl) }.getOrNull() ?: continue
            if (enforceAiCid && isAi && cid > 0L && !safeUrl.contains(cid.toString())) continue
            out.add(SubtitleTrack(lan, lanDoc, safeUrl, isAi, aiStatus))
        }
        return out
    }

    private fun isChineseLan(lan: String): Boolean {
        val clean = lan.lowercase().removePrefix("ai-")
        return clean == "zh" || clean.startsWith("zh-") || clean.startsWith("zh_")
    }

    private fun subtitlePriority(track: SubtitleTrack, preferredLang: String): Int {
        val pref = preferredLang.trim().lowercase()
        val lan = track.lan.lowercase()
        val clean = lan.removePrefix("ai-")
        if (pref.isNotEmpty() && pref != "auto") {
            // Exact tag match (e.g. "ai-zh", "ai-en", "ai-ja", "zh-hans")
            if (lan == pref) return 0
            // Explicit AI-<lang> request: strongly prefer AI track of that base language first, then CC of that language
            if (pref.startsWith("ai-")) {
                val targetClean = pref.removePrefix("ai-")
                if (track.isAi && (clean == targetClean || clean.startsWith("$targetClean-") || clean.startsWith("${targetClean}_"))) return 1
                if (clean == targetClean || clean.startsWith("$targetClean-") || clean.startsWith("${targetClean}_")) return 2
            } else {
                // Non-AI language request (e.g. "zh", "ja", "en", "ko"): prefer human CC first, then AI of same language
                if (!track.isAi && (clean == pref || clean.startsWith("$pref-") || clean.startsWith("${pref}_"))) return 1
                if (clean == pref || clean.startsWith("$pref-") || clean.startsWith("${pref}_") || pref.startsWith("$clean-") || pref.startsWith("${clean}_")) return 2
            }
            // Preference for subtitle kind
            if (pref == "ai" && track.isAi) return 3
            if ((pref == "cc" || pref == "original" || pref == "human" || pref == "source") && !track.isAi) return 3
        }
        // Fallback: original smart priority (Chinese-first)
        return when {
            !track.isAi && isChineseLan(track.lan) -> 10 // Original human CC Chinese
            !track.isAi -> 11                            // Original human CC (e.g. ja/en original lyrics)
            track.isAi && isChineseLan(track.lan) -> 12  // Bilibili AI Chinese (ai-zh)
            track.isAi && clean.startsWith("en") -> 13   // Bilibili AI English
            track.isAi && clean.startsWith("ja") -> 14   // Bilibili AI Japanese
            track.isAi -> 15                             // Other AI subtitles
            else -> 16
        }
    }

    private fun validateSubtitleUrl(raw: String): String {
        val secure = when {
            raw.startsWith("//") -> "https:$raw"
            raw.startsWith("http://") -> raw.replaceFirst("http://", "https://")
            else -> raw
        }
        val parsed = runCatching { URL(secure) }.getOrElse { throw IOException("B站字幕地址无效", it) }
        val host = parsed.host.lowercase()
        val allowed = host == "hdslb.com" || host.endsWith(".hdslb.com") ||
            host == "bilibili.com" || host.endsWith(".bilibili.com")
        if (parsed.protocol != "https" || !allowed) throw IOException("B站字幕地址不在允许域名内")
        return secure
    }

    private fun downloadSubtitleJson(url: String, referer: String): List<LyricsParser.TimedCaption> {
        val root = getJson(url, referer)
        val body = arrayAt(root, "body") ?: return emptyList()
        val cues = ArrayList<LyricsParser.TimedCaption>(body.size())
        for (element in body) {
            if (!element.isJsonObject) continue
            val item = element.asJsonObject
            val content = string(item, "content").replace('\n', ' ').trim()
            if (content.isEmpty()) continue
            val fromSec = runCatching { item.get("from")?.asDouble }.getOrNull() ?: continue
            val toSec = runCatching { item.get("to")?.asDouble }.getOrNull() ?: (fromSec + 0.5)
            val startMs = (fromSec * 1000.0).toLong().coerceAtLeast(0L)
            val endMs = (toSec * 1000.0).toLong().coerceAtLeast(startMs + 250L)
            cues.add(LyricsParser.TimedCaption(startMs, endMs, content))
        }
        return cues
    }

    private fun audioUrlCandidates(item: JsonObject): List<String> {
        val result = ArrayList<String>()
        for (key in arrayOf("baseUrl", "base_url", "url")) {
            string(item, key).takeIf { it.isNotBlank() }?.let(result::add)
        }
        for (key in arrayOf("backupUrl", "backup_url")) {
            val backup = arrayAt(item, key) ?: continue
            for (entry in backup) {
                if (entry.isJsonPrimitive && !entry.isJsonNull) {
                    entry.asString.takeIf { it.isNotBlank() }?.let(result::add)
                }
            }
        }
        return result
    }

    private fun videoAudioInfo(song: Song, bvid: String, needSubtitles: Boolean = false): VideoAudioInfo {
        val requestedCid = song.providerAlbumId.toLongOrNull()?.takeIf { it > 0L }
        if (!needSubtitles && requestedCid != null && song.durationMs > 0L) {
            return VideoAudioInfo(song.id, requestedCid, song.durationMs)
        }

        val viewResult = runCatching {
            val root = getJson("$API/x/web-interface/view?bvid=${encode(bvid)}", "$WEB/video/$bvid")
            requireCodeZero(root, "B站视频详情")
            val data = objectAt(root, "data") ?: throw IOException("B站未返回视频详情")
            val aid = number(data, "aid").takeIf { it > 0L } ?: song.id
            val pages = arrayAt(data, "pages")
            val firstPage = pages?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
            val cid = number(firstPage, "cid").takeIf { it > 0L } ?: number(data, "cid")
            val duration = number(firstPage, "duration").takeIf { it > 0L }?.times(1000L)
                ?: number(data, "duration").takeIf { it > 0L }?.times(1000L)
                ?: song.durationMs
            val viewSubs = if (needSubtitles) {
                parseSubtitleTracks(arrayAt(objectAt(data, "subtitle"), "list"), cid, enforceAiCid = false)
            } else {
                emptyList()
            }
            VideoAudioInfo(aid, cid, duration, viewSubs)
        }
        if (viewResult.isSuccess) return viewResult.getOrThrow()

        // Fallback to pagelist when x/web-interface/view is rate-limited (e.g. HTTP 412).
        val pageRoot = getJson("$API/x/player/pagelist?bvid=${encode(bvid)}", "$WEB/video/$bvid")
        requireCodeZero(pageRoot, "B站分P列表")
        val first = arrayAt(pageRoot, "data")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
            ?: throw viewResult.exceptionOrNull()!!
        val cid = number(first, "cid")
        val duration = number(first, "duration").takeIf { it > 0L }?.times(1000L) ?: song.durationMs
        return VideoAudioInfo(song.id, cid, duration)
    }

    private fun durationMs(value: JsonElement?): Long {
        if (value == null || value.isJsonNull || !value.isJsonPrimitive) return 0L
        val raw = runCatching { value.asString.trim() }.getOrDefault("")
        if (raw.isEmpty()) return 0L
        if (raw.contains(':')) {
            val parts = raw.split(':')
            if (parts.size !in 2..3) return 0L
            val numbers = parts.map { it.toLongOrNull() ?: return 0L }
            var seconds = 0L
            for (part in numbers) seconds = seconds * 60L + part
            return (seconds * 1000L).coerceAtLeast(0L)
        }
        val seconds = raw.toLongOrNull() ?: return 0L
        return if (seconds > 0L) seconds * 1000L else 0L
    }

    private fun cleanTitle(raw: String): String = raw
        .replace(Regex("<[^>]*>"), "")
        .replace("&amp;", "&", ignoreCase = true)
        .replace("&lt;", "<", ignoreCase = true)
        .replace("&gt;", ">", ignoreCase = true)
        .replace("&quot;", "\"", ignoreCase = true)
        .replace("&#39;", "'", ignoreCase = true)
        .replace("&#x27;", "'", ignoreCase = true)
        .replace("&nbsp;", " ", ignoreCase = true)
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun secureImage(raw: String): String = when {
        raw.startsWith("//") -> "https:$raw"
        raw.startsWith("http://") -> raw.replaceFirst("http://", "https://")
        raw.startsWith("https://") -> raw
        else -> ""
    }

    private fun validateDashAudioUrl(raw: String): String {
        val safe = validateMediaUrl(raw)
        val mediaPath = runCatching { URL(safe).path.lowercase() }.getOrDefault("")
        if (!mediaPath.endsWith(".m4s")) throw IOException("B站 DASH 音频不是 .m4s 文件")
        return safe
    }

    private fun validateMediaUrl(raw: String): String {
        val secure = when {
            raw.startsWith("//") -> "https:$raw"
            raw.startsWith("http://") -> raw.replaceFirst("http://", "https://")
            else -> raw
        }
        val parsed = runCatching { URL(secure) }.getOrElse { throw IOException("B站返回的媒体地址无效", it) }
        val host = parsed.host.lowercase()
        val allowed = host == "bilivideo.com" || host.endsWith(".bilivideo.com") ||
            host == "bilivideo.net" || host.endsWith(".bilivideo.net") ||
            host == "bilivideo.cn" || host.endsWith(".bilivideo.cn") ||
            host == "hdslb.com" || host.endsWith(".hdslb.com") ||
            host.endsWith(".akamaized.net")
        if (parsed.protocol != "https" || !allowed) throw IOException("B站返回了非安全或非预期媒体地址")
        return secure
    }

    private fun requireCodeZero(root: JsonObject, action: String) {
        val code = number(root, "code")
        if (code != 0L) {
            val reason = string(root, "message").ifEmpty { string(root, "msg") }
            throw IOException("$action：B站返回 $code${if (reason.isEmpty()) "" else "（$reason）"}")
        }
    }

    private fun getJson(url: String, referer: String): JsonObject {
        val text = requestText(url, referer, MAX_JSON_RESPONSE_BYTES)
        return runCatching { JsonParser.parseString(text).asJsonObject }
            .getOrElse { throw IOException("B站 API 返回了无效 JSON", it) }
    }

    private fun requestText(url: String, referer: String, maxBytes: Int): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8000
            connection.readTimeout = 15000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Referer", referer)
            connection.setRequestProperty("Origin", WEB)
            connection.setRequestProperty("Accept", "application/json, text/plain, */*")
            connection.setRequestProperty("Accept-Encoding", "identity")
            val cookie = ensureGuestCookie()
            if (cookie.isNotEmpty()) connection.setRequestProperty("Cookie", cookie)
            val status = connection.responseCode
            if (status !in 200..299) throw IOException("B站 HTTP $status")
            var input: java.io.InputStream = connection.inputStream
            if (connection.contentEncoding?.contains("gzip", ignoreCase = true) == true) {
                input = GZIPInputStream(input)
            }
            val bytes = input.use { stream ->
                val output = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = stream.read(chunk)
                    if (count < 0) break
                    if (count == 0) continue
                    total += count
                    if (total > maxBytes) throw IOException("B站响应超过大小限制")
                    output.write(chunk, 0, count)
                }
                output.toByteArray()
            }
            return String(bytes, StandardCharsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }

    /** Bootstrap only anonymous anti-bot device cookies; never stores SESSDATA. */
    private fun ensureGuestCookie(): String {
        val now = System.currentTimeMillis()
        if (guestCookie.isNotEmpty() && guestCookieExpiresAt > now) return guestCookie
        synchronized(this) {
            val checkedAt = System.currentTimeMillis()
            if (guestCookie.isNotEmpty() && guestCookieExpiresAt > checkedAt) return guestCookie
            val connection = runCatching { URL("$WEB/").openConnection() as HttpURLConnection }.getOrNull()
                ?: return guestCookie
            try {
                connection.connectTimeout = 7000
                connection.readTimeout = 9000
                connection.instanceFollowRedirects = true
                connection.setRequestProperty("User-Agent", USER_AGENT)
                connection.setRequestProperty("Accept", "text/html,application/xhtml+xml")
                val status = connection.responseCode
                if (status !in 200..399) return guestCookie
                val cookies = LinkedHashMap<String, String>()
                connection.headerFields.entries
                    .filter { it.key?.equals("Set-Cookie", ignoreCase = true) == true }
                    .flatMap { it.value ?: emptyList() }
                    .forEach { header ->
                        val pair = header.substringBefore(';').split('=', limit = 2)
                        if (pair.size == 2 && (pair[0] == "buvid3" || pair[0] == "b_nut")) {
                            cookies[pair[0]] = pair[1]
                        }
                    }
                val buvid = cookies["buvid3"]
                if (!buvid.isNullOrBlank()) {
                    guestCookie = buildString {
                        append("buvid3=").append(buvid)
                        cookies["b_nut"]?.let { append("; b_nut=").append(it) }
                    }
                    guestCookieExpiresAt = checkedAt + TimeUnit.HOURS.toMillis(12)
                }
                return guestCookie
            } catch (_: Exception) {
                return guestCookie
            } finally {
                runCatching { connection.inputStream.close() }
                connection.disconnect()
            }
        }
    }

    private fun ensureWbiMixinKey(): String {
        val now = System.currentTimeMillis()
        if (wbiMixinKey.length == 32 && wbiMixinKeyExpiresAt > now) return wbiMixinKey
        synchronized(this) {
            val checkedAt = System.currentTimeMillis()
            if (wbiMixinKey.length == 32 && wbiMixinKeyExpiresAt > checkedAt) return wbiMixinKey
            runCatching {
                val nav = getJson("$API/x/web-interface/nav", "$WEB/")
                val wbiImg = objectAt(objectAt(nav, "data"), "wbi_img") ?: return wbiMixinKey
                val imgKey = string(wbiImg, "img_url").substringAfterLast('/').substringBefore('.')
                val subKey = string(wbiImg, "sub_url").substringAfterLast('/').substringBefore('.')
                val raw = imgKey + subKey
                if (raw.length >= 64) {
                    val sb = StringBuilder(32)
                    for (i in 0 until 32) {
                        sb.append(raw[WBI_MIXIN_INDEX[i]])
                    }
                    wbiMixinKey = sb.toString()
                    wbiMixinKeyExpiresAt = checkedAt + TimeUnit.HOURS.toMillis(6)
                }
            }
            return wbiMixinKey
        }
    }

    private fun signWbiQuery(params: Map<String, String>): String {
        val mixin = ensureWbiMixinKey()
        if (mixin.length != 32) return query(params)
        val sorted = TreeMap<String, String>()
        for ((k, v) in params) {
            sorted[k] = v.filter { it != '!' && it != '\'' && it != '(' && it != ')' && it != '*' }
        }
        sorted["wts"] = (System.currentTimeMillis() / 1000L).toString()
        val encodedQuery = sorted.entries.joinToString("&") {
            "${wbiEncode(it.key)}=${wbiEncode(it.value)}"
        }
        val md5 = MessageDigest.getInstance("MD5").digest((encodedQuery + mixin).toByteArray(StandardCharsets.UTF_8))
        val wRid = buildString(32) {
            for (b in md5) append(String.format("%02x", b.toInt() and 0xFF))
        }
        return "$encodedQuery&w_rid=$wRid"
    }

    private fun wbiEncode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")

    private fun query(params: Map<String, String>): String = params.entries.joinToString("&") {
        "${encode(it.key)}=${encode(it.value)}"
    }

    private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)
}
