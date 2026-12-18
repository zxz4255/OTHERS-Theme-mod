/*
 * This file is part of LiquidBounce. SPDX-License-Identifier: GPL-3.0-or-later
 * Protocol reference: lxserver 6ba3d7d (Apache-2.0), see references/music078/README.md.
 * Account authorization is always decided by KuGou; no VIP claims or anonymous bypass.
 */
package net.ccbluex.liquidbounce.features.module.modules.misc.music

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest

/** Separable wire protocol so requests, routing, signatures and denials can be tested offline. */
internal class KugouPlayback(private val transport: Transport = HttpTransport, private val clock: () -> Long = System::currentTimeMillis) {
    class Session(val userId: Long, val token: String, val mid: String, val dfid: String = "-") {
        init {
            require(userId > 0 && token.isNotBlank() && token.length <= 4096 && token.none { it == '\r' || it == '\n' || it == ';' }) { "酷狗登录态不完整，请重新扫码" }
            require(mid.matches(Regex("[a-zA-Z0-9_-]{8,64}")) && dfid.matches(Regex("[a-zA-Z0-9_-]{1,128}"))) { "酷狗设备标识无效，请重新扫码" }
        }
        override fun toString() = "KuGouSession(redacted)"
    }
    class Request(val base: String, val path: String, val params: Map<String, String>, val headers: Map<String, String>, val body: String? = null) {
        override fun toString() = "KuGouRequest($path)"
    }
    fun interface Transport { fun exchange(request: Request): JsonObject }
    enum class FailureKind { LOGIN, API, PROTOCOL, NETWORK, FORMAT }
    class Failure(val kind: FailureKind, val stage: String, val code: Long = 0, detail: String) : IOException("$stage：$detail")
    data class Asset(val hash: String, val quality: String, val audioId: String)
    data class Resolved(val url: String, val durationMs: Long, val quality: String, val backupUrls: List<String> = emptyList())

    private fun str(root: JsonObject, key: String) = runCatching { root.get(key)?.asString.orEmpty() }.getOrDefault("")
    private fun number(root: JsonObject, key: String) = str(root, key).toLongOrNull() ?: 0L
    private fun obj(root: JsonObject, key: String) = root.get(key)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun validHash(value: String) = value.matches(Regex("[a-fA-F0-9]{32}"))

    private fun call(
        session: Session,
        path: String,
        args: Map<String, String> = emptyMap(),
        router: String? = null,
        body: JsonObject? = null,
        concept: Boolean = true,
    ): JsonObject {
        val time = (clock() / 1000).toString()
        val appid = if (concept) "3116" else "1005"
        val clientver = if (concept) "11440" else "20489"
        val salt = if (concept) LITE_SALT else STANDARD_SALT
        val ua = if (concept) LITE_UA else STANDARD_UA
        val params = linkedMapOf(
            "dfid" to session.dfid,
            "mid" to session.mid,
            "uuid" to "-",
            "appid" to appid,
            "clientver" to clientver,
            "clienttime" to time,
        )
        params.putAll(args)
        params["userid"] = session.userId.toString(); params["token"] = session.token
        val content = body?.toString()
        params["signature"] = signature(params, content.orEmpty(), salt)
        val headers = linkedMapOf(
            "User-Agent" to ua,
            "dfid" to session.dfid,
            "mid" to session.mid,
            "clienttime" to time,
            "kg-rc" to "1",
            "kg-thash" to "5d816a0",
            "kg-rec" to "1",
            "kg-rf" to "B9EDA08A64250DEFFBCADDEE00F8F25F",
        )
        if (router != null) headers["x-router"] = router
        // Values here are the SAME snapshot used for query signing, never mutable global credentials.
        headers["Cookie"] = "token=${session.token}; userid=${session.userId}; mid=${session.mid}; dfid=${session.dfid}"
        return try { transport.exchange(Request(GATEWAY, path, params, headers, content)) }
        catch (e: Failure) { throw e }
        catch (e: IOException) { throw Failure(FailureKind.NETWORK, path, detail = "酷狗网络请求失败（${KugouTls.briefIoCause(e)}）") }
        catch (e: Exception) { throw Failure(FailureKind.PROTOCOL, path, detail = "酷狗响应格式无效（${KugouTls.briefIoCause(e)}）") }
    }

    private fun requireSuccess(root: JsonObject, stage: String, session: Session) {
        val code = number(root, "error_code").takeIf { it != 0L } ?: number(root, "errcode")
        if (code == 35005L) throw Failure(FailureKind.LOGIN, stage, code, "概念版登录态失效或客户端身份不匹配，请退出酷狗登录后重新选择概念版扫码")
        if (code != 0L || number(root, "status") != 1L) {
            val raw = listOf("error_msg", "errmsg", "error", "msg", "message").map { str(root, it) }.firstOrNull { it.isNotBlank() }.orEmpty()
            val safe = raw.replace(session.token, "[凭据]").replace(session.mid, "[设备]")
                .replace(Regex("https?://\\S+"), "[地址]").replace(Regex("[\\r\\n\\t]"), " ").replace(Regex("[a-zA-Z0-9+/=_-]{20,}"), "[已隐藏]").take(160)
            val detail = if (code == 35002L) "接口参数或客户端身份被拒绝，不代表账号没有 VIP"
                else safe.ifBlank { "平台拒绝请求（status=${str(root, "status").ifBlank { "缺失" }}，code=$code）" }
            throw Failure(FailureKind.API, stage, code, "$detail（code=$code）")
        }
    }

    private fun userAuth(session: Session): String {
        val root = call(session, "/v1/user_verify", mapOf("module_id" to "51"), TRACKER_ROUTER)
        requireSuccess(root, "酷狗概念版用户验证", session)
        val data = obj(root, "data") ?: throw Failure(FailureKind.PROTOCOL, "用户验证", detail = "缺少授权数据")
        // Some successful responses have auth but NO `valid` field. Absence must not become false.
        if (data.has("valid") && str(data, "valid") !in listOf("1", "true")) throw Failure(FailureKind.LOGIN, "用户验证", detail = "平台未通过账号验证，请重新扫码")
        return str(data, "auth").takeIf { it.isNotBlank() } ?: throw Failure(FailureKind.PROTOCOL, "用户验证", detail = "未返回用户授权串")
    }

    private fun assets(session: Session, song: Song, concept: Boolean = true): List<Asset> {
        val fallbackAudioId = song.providerAlbumAudioId.toLongOrNull()?.takeIf { it > 0 }?.toString() ?: "0"
        val fallback = listOf(Asset(song.providerHash.lowercase(), "128", fallbackAudioId))
        val body = JsonObject().apply {
            addProperty("appid", if (concept) 3116 else 1005)
            addProperty("area_code", 1)
            addProperty("behavior", "play")
            addProperty("clientver", if (concept) 11440 else 20489)
            addProperty("need_hash_offset", 1)
            addProperty("relate", 1)
            addProperty("support_verify", 1)
            add("resource", com.google.gson.JsonArray().apply { add(JsonObject().apply {
                addProperty("type", "audio"); addProperty("page_id", 0); addProperty("hash", song.providerHash.lowercase())
                addProperty("album_id", song.providerAlbumId.toLongOrNull()?.takeIf { it > 0 } ?: 0L)
            }) })
            add("qualities", com.google.gson.JsonArray().apply { listOf("128", "320", "flac").forEach { add(it) } })
        }
        val root = runCatching {
            call(session, "/v2/get_res_privilege/lite", router = "media.store.kugou.com", body = body, concept = concept)
        }.getOrElse { error ->
            if (error is Failure && (error.kind == FailureKind.LOGIN || error.kind == FailureKind.NETWORK)) throw error
            return fallback
        }
        if (number(root, "error_code") == 35005L || number(root, "errcode") == 35005L) {
            requireSuccess(root, "酷狗音质信息", session)
        }
        val row = root.get("data")?.takeIf { it.isJsonArray }?.asJsonArray?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
            ?: return fallback
        val audioId = str(row, "album_audio_id").toLongOrNull()?.takeIf { it > 0 }?.toString() ?: fallbackAudioId
        // privilege/pay_type describe catalogue pricing, NOT whether this logged-in account may play.
        val resolved = row.get("relate_goods")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { item ->
            if (!item.isJsonObject) return@mapNotNull null
            val value = item.asJsonObject; val hash = str(value, "hash"); val quality = str(value, "quality")
            if (quality in listOf("128", "320", "flac") && validHash(hash)) Asset(hash.lowercase(), quality, audioId) else null
        }?.distinctBy { it.quality }.orEmpty()
        return resolved.ifEmpty { listOf(Asset(song.providerHash.lowercase(), "128", audioId)) }
    }

    fun resolve(song: Song, level: String, session: Session, concept: Boolean = true): Resolved {
        require(validHash(song.providerHash)) { "酷狗歌曲缺少有效 hash" }
        val available = assets(session, song, concept)
        val qualities = when (level) {
            "lossless" -> listOf("flac", "320", "128")
            "standard" -> listOf("128")
            else -> listOf("320", "128")
        }
        val orderedAssets = buildList {
            for (quality in qualities) {
                available.firstOrNull { it.quality == quality }?.let(::add)
            }
            if (isEmpty()) addAll(available)
        }

        // Concept mode first tries the 3-step /v1/user_verify -> /v1/authorization -> /tracker/v5/url flow.
        var conceptAuth: String? = null
        var failure: Failure? = null
        if (concept) {
            try {
                conceptAuth = userAuth(session)
            } catch (e: Failure) {
                if (e.kind == FailureKind.LOGIN || e.kind == FailureKind.NETWORK) throw e
                failure = e
            }
        }

        for (asset in orderedAssets) {
            if (concept && conceptAuth != null) {
                try {
                    return resolveConceptAsset(song, asset, session, conceptAuth)
                } catch (e: Failure) {
                    if (e.kind == FailureKind.LOGIN || e.kind == FailureKind.NETWORK) throw e
                    failure = e
                }
            }
            // Account-authenticated /v5/url (both Standard appid=1005 and Concept appid=3116)
            try {
                return resolveV5Url(song, asset, session, concept)
            } catch (e: Failure) {
                if (e.kind == FailureKind.LOGIN || e.kind == FailureKind.NETWORK) throw e
                failure = e
            }
            // Account-authenticated /v6/priv_url (MakcRe song_url_new)
            try {
                return resolvePrivUrl(song, asset, session, concept)
            } catch (e: Failure) {
                if (e.kind == FailureKind.LOGIN || e.kind == FailureKind.NETWORK) throw e
                failure = e
            }
        }
        throw failure ?: Failure(FailureKind.PROTOCOL, "酷狗取流", detail = "歌曲未提供所选音质或可用的较低音质")
    }

    private fun resolveConceptAsset(song: Song, asset: Asset, session: Session, userAuth: String): Resolved {
        val root = call(session, "/v1/authorization", mapOf("authorization" to userAuth, "module_id" to "51", "clientver" to "11561", "album_audio_id" to asset.audioId, "hash" to asset.hash), TRACKER_ROUTER, concept = true)
        requireSuccess(root, "酷狗概念版单曲授权", session)
        val data = obj(root, "data") ?: throw Failure(FailureKind.PROTOCOL, "单曲授权", detail = "缺少授权数据")
        val auth = str(data, "auth"); val openTime = number(data, "open_time")
        if (auth.isBlank() || openTime <= 0) throw Failure(FailureKind.PROTOCOL, "单曲授权", detail = "缺少歌曲授权串或 open_time")
        val params = mapOf("album_id" to (song.providerAlbumId.toLongOrNull()?.takeIf { it > 0 } ?: 0L).toString(),
            "area_code" to "1", "module" to "", "hash" to asset.hash, "need_m" to "0", "ssa_flag" to "is_fromtrack", "version" to "11430",
            // Keep file identity stable: do not request an alternate OGG rendition.
            "open_time" to openTime.toString(), "ptype" to "0", "need_ogg" to "0", "page_id" to "967177915", "auth" to auth, "mtype" to "0", "quality" to asset.quality,
            "album_audio_id" to asset.audioId, "behavior" to "play", "pid" to "411", "module_id" to "51", "cmd" to "26", "ppage_id" to "356753938,823673182,967485191",
            "clientver" to "11561", "pidversion" to "3001", "cdnBackup" to "1", "key" to md5(asset.hash + KEY_SALT + "3116" + session.mid + session.userId))
        // Deliberately NO x-router here: the gateway owns /tracker/v5/url, not the auth router.
        val stream = call(session, "/tracker/v5/url", params, concept = true)
        requireSuccess(stream, "酷狗概念版播放地址", session)
        return parseStream(stream, asset.hash, asset.quality)
    }

    private fun resolveV5Url(song: Song, asset: Asset, session: Session, concept: Boolean): Resolved {
        val appid = if (concept) "3116" else "1005"
        val keySalt = if (concept) KEY_SALT else STANDARD_KEY_SALT
        val pid = if (concept) "411" else "2"
        val params = mapOf(
            "album_id" to (song.providerAlbumId.toLongOrNull()?.takeIf { it > 0 } ?: 0L).toString(),
            "album_audio_id" to asset.audioId,
            "area_code" to "1",
            "hash" to asset.hash,
            "ssa_flag" to "is_fromtrack",
            "version" to (if (concept) "11440" else "11430"),
            "page_id" to "151369488",
            "quality" to asset.quality,
            "behavior" to "play",
            "pid" to pid,
            "cmd" to "26",
            "pidversion" to "3001",
            "IsFreePart" to "0",
            "need_ogg" to "0",
            "ppage_id" to "463467626,350369493,788954147",
            "cdnBackup" to "1",
            "key" to md5(asset.hash + keySalt + appid + session.mid + session.userId),
        )
        val stream = call(session, "/v5/url", params, router = "trackercdn.kugou.com", concept = concept)
        requireSuccess(stream, if (concept) "酷狗概念版 v5 播放地址" else "酷狗标准版授权取流", session)
        return parseStream(stream, asset.hash, asset.quality)
    }

    private fun resolvePrivUrl(song: Song, asset: Asset, session: Session, concept: Boolean): Resolved {
        val appid = if (concept) "3116" else "1005"
        val now = clock()
        val body = JsonObject().apply {
            addProperty("area_code", "1")
            addProperty("behavior", "play")
            add("qualities", com.google.gson.JsonArray().apply { add(asset.quality) })
            add("resource", JsonObject().apply {
                addProperty("album_audio_id", asset.audioId.toLongOrNull() ?: 0L)
                addProperty("collect_list_id", "3")
                addProperty("collect_time", now)
                addProperty("hash", asset.hash)
                addProperty("id", 0)
                addProperty("page_id", 1)
                addProperty("type", "audio")
            })
            addProperty("token", session.token)
            add("tracker_param", JsonObject().apply {
                addProperty("all_m", 1)
                addProperty("auth", "")
                addProperty("is_free_part", 0)
                addProperty("key", md5(asset.hash + KEY_SALT + appid + session.mid + session.userId))
                addProperty("module_id", 0)
                addProperty("need_climax", 1)
                addProperty("need_xcdn", 1)
                addProperty("open_time", "")
                addProperty("pid", "411")
                addProperty("pidversion", "3001")
                addProperty("priv_vip_type", "6")
                addProperty("viptoken", "")
            })
            addProperty("userid", session.userId.toString())
            addProperty("vip", 1)
        }
        val root = call(session, "/v6/priv_url", router = "tracker.kugou.com", body = body, concept = concept)
        requireSuccess(root, if (concept) "酷狗概念版 v6 播放地址" else "酷狗标准版 v6 播放地址", session)
        return parsePrivUrlStream(root, asset.hash, asset.quality)
    }

    private fun parsePrivUrlStream(root: JsonObject, expectedHash: String, quality: String): Resolved {
        val rows = root.get("data")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: return parseStream(root, expectedHash, quality)
        val candidates = ArrayList<JsonObject>()
        for (el in rows) {
            if (!el.isJsonObject) continue
            val row = el.asJsonObject
            if (str(row, "hash").equals(expectedHash, true)) candidates.add(row)
            row.get("relate_goods")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { item ->
                if (item.isJsonObject && str(item.asJsonObject, "hash").equals(expectedHash, true)) {
                    candidates.add(item.asJsonObject)
                }
            }
        }
        val target = candidates.firstOrNull { row ->
            val info = obj(row, "info")
            val through = obj(info ?: row, "tracker_through")
            val parts = listOfNotNull(row, info, through)
            parts.any { p ->
                listOf("url", "backupUrl", "backupdownurl", "backup_url").any { key ->
                    val v = p.get(key)
                    v != null && !v.isJsonNull && ((v.isJsonArray && v.asJsonArray.size() > 0) || (v.isJsonPrimitive && v.asString.isNotBlank()))
                }
            }
        } ?: throw Failure(FailureKind.API, "酷狗 v6 播放地址", detail = "平台未返回完整播放地址（可能需要会员或重新登录）")

        val info = obj(target, "info")
        val through = obj(info ?: target, "tracker_through")
        val parts = listOfNotNull(root, target, info, through)
        if (parts.any { o -> listOf("is_free_part", "IsFreePart", "is_trial", "preview").any { str(o, it) in listOf("1", "true") } }) {
            throw Failure(FailureKind.API, "酷狗 v6 播放地址", detail = "平台仅提供试听，不作为完整曲目播放")
        }
        val urls = extractSecureUrls(parts)
        val primary = urls.firstOrNull()
            ?: throw Failure(FailureKind.FORMAT, "酷狗 v6 播放地址", detail = "平台未提供安全的音频地址")
        val durationMs = extractDurationMs(parts)
        return Resolved(primary, durationMs, quality, urls.drop(1))
    }

    companion object {
        const val LITE_SALT = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
        const val STANDARD_SALT = "OIlwieks28dk2k092lksi2UIkp"
        const val LITE_UA = "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi"
        const val STANDARD_UA = "Android-AndroidPhone-11430-0-0-NetMusic-wifi"
        private const val KEY_SALT = "185672dd44712f60bb1736df5a377e82"
        private const val STANDARD_KEY_SALT = "57ae12eb6890223e355ccfcb74edf70d"
        private const val TRACKER_ROUTER = "trackercdngz.kugou.com"
        private const val GATEWAY = "https://gateway.kugou.com"
        fun md5(value: String): String = MessageDigest.getInstance("MD5").digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
        fun signature(params: Map<String, String>, body: String, salt: String): String = md5(salt + params.filterKeys { it != "signature" }.toSortedMap().entries.joinToString("") { "${it.key}=${it.value}" } + body + salt)
        /** QR creation intentionally uses 1001, result polling uses 3116/1005. */
        fun loginRequest(path: String, concept: Boolean, mid: String, guid: String, key: String = "", now: Long = System.currentTimeMillis()): Request {
            require(path in listOf("/v2/qrcode", "/v2/get_userinfo_qrcode"))
            require(mid.matches(Regex("[a-zA-Z0-9_-]{8,64}")) && guid.matches(Regex("[a-fA-F0-9-]{16,64}")))
            val time = now.toString()
            val params = linkedMapOf("dfid" to "-", "mid" to mid, "uuid" to "-", "appid" to (if (path == "/v2/qrcode") "1001" else if (concept) "3116" else "1005"),
                "clientver" to (if (concept) "11440" else "20489"), "clienttime" to time, "plat" to "4", "srcappid" to "2919")
            if (path == "/v2/qrcode") {
                params["type"] = "1"
                params["qrcode_txt"] = "https://h5.kugou.com/apps/loginQRCode/html/index.html?appid=${if (concept) "3116" else "1005"}&"
            } else { require(key.isNotBlank()); params["qrcode"] = key }
            params["signature"] = signature(params, "", "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt")
            val headers = linkedMapOf("User-Agent" to (if (concept) LITE_UA else STANDARD_UA), "dfid" to "-", "mid" to mid, "clienttime" to time,
                "kg-rc" to "1", "kg-thash" to "5d816a0", "kg-rec" to "1", "kg-rf" to "B9EDA08A64250DEFFBCADDEE00F8F25F",
                "Cookie" to "KUGOU_API_GUID=$guid; KUGOU_API_MID=$mid; dfid=-")
            return Request("https://login-user.kugou.com", path, params, headers)
        }

        internal fun extractSecureUrls(parts: List<JsonObject>): List<String> {
            val urls = parts.flatMap { o ->
                listOf("url", "backupUrl", "backupdownurl", "backup_url").flatMap { key ->
                    val value = o.get(key)
                    when {
                        value == null || value.isJsonNull -> emptyList()
                        value.isJsonArray -> value.asJsonArray.mapNotNull { runCatching { it.asString }.getOrNull() }
                        else -> listOfNotNull(runCatching { value.asString }.getOrNull())
                    }
                }
            }
            // Upgrade http CDN mirrors to HTTPS while preserving distinct mirrors for failover.
            return urls.map { it.trim().replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://") }
                .filter { value ->
                    runCatching {
                        val uri = URI(value)
                        uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.rawUserInfo == null
                    }.getOrDefault(false)
                }
                .distinct()
        }

        internal fun extractDurationMs(parts: List<JsonObject>): Long {
            fun str(o: JsonObject, key: String) = runCatching { o.get(key)?.asString.orEmpty() }.getOrDefault("")
            val millis = parts.firstNotNullOfOrNull { str(it, "timelength").toLongOrNull()?.takeIf { n -> n > 0 } }
                ?: parts.firstNotNullOfOrNull { str(it, "duration").toLongOrNull()?.takeIf { n -> n > 0 } }
            val seconds = parts.firstNotNullOfOrNull { str(it, "timeLength").toLongOrNull()?.takeIf { n -> n > 0 } }
            if (millis != null) {
                return if (millis > 36_000L) millis else millis * 1000L
            }
            return seconds?.takeIf { it < Long.MAX_VALUE / 1000 }?.times(1000) ?: 0L
        }

        fun parseStream(root: JsonObject, expectedHash: String, quality: String): Resolved {
            fun str(o: JsonObject, key: String) = runCatching { o.get(key)?.asString.orEmpty() }.getOrDefault("")
            val parts = listOfNotNull(root, root.get("data")?.takeIf { it.isJsonObject }?.asJsonObject)
            val reqHashes = parts.map { str(it, "req_hash").trim() }.filter { it.isNotBlank() }
            if (reqHashes.isNotEmpty()) {
                if (reqHashes.any { !it.equals(expectedHash, true) }) {
                    throw Failure(FailureKind.PROTOCOL, "播放地址", detail = "返回 req_hash 与请求音质不匹配")
                }
            } else {
                val hashes = parts.flatMap { o -> listOf("hash", "filehash", "file_hash").map { str(o, it).trim() } }.filter { it.isNotBlank() }
                if (hashes.any { !it.equals(expectedHash, true) }) {
                    throw Failure(FailureKind.PROTOCOL, "播放地址", detail = "返回 hash 与请求音质不匹配")
                }
            }
            if (parts.any { o -> listOf("is_free_part", "IsFreePart", "is_trial", "preview").any { str(o, it) in listOf("1", "true") } })
                throw Failure(FailureKind.API, "播放地址", detail = "平台仅提供试听，不作为完整曲目播放")
            val secureUrls = extractSecureUrls(parts)
            val url = secureUrls.firstOrNull()
                ?: throw Failure(FailureKind.FORMAT, "播放地址", detail = "平台未提供安全的音频地址")
            return Resolved(url, extractDurationMs(parts), quality, secureUrls.drop(1))
        }
    }

    internal object HttpTransport : Transport {
        private fun executeOnce(base: String, request: Request, includeRouter: Boolean): Pair<Int, String> {
            val query = request.params.entries.joinToString("&") {
                URLEncoder.encode(it.key, Charsets.UTF_8) + "=" + URLEncoder.encode(it.value, Charsets.UTF_8)
            }
            val connection = URI(base + request.path + "?" + query).toURL().openConnection() as HttpURLConnection
            KugouTls.configure(connection, alwaysApply = true)
            try {
                connection.connectTimeout = 10000; connection.readTimeout = 12000; connection.instanceFollowRedirects = true
                connection.setRequestProperty("Accept", "application/json, text/plain, */*")
                connection.setRequestProperty("Accept-Encoding", "gzip")
                connection.setRequestProperty("Connection", "close")
                request.headers.forEach { (key, value) ->
                    if (includeRouter || !key.equals("x-router", ignoreCase = true)) {
                        connection.setRequestProperty(key, value)
                    }
                }
                request.body?.let { body ->
                    connection.requestMethod = "POST"; connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val status = connection.responseCode
                val text = KugouTls.readResponseText(connection)
                return status to text
            } finally { connection.disconnect() }
        }

        override fun exchange(request: Request): JsonObject {
            val router = request.headers["x-router"].orEmpty()
            var primaryError: IOException? = null
            var status = 0
            var text = ""

            try {
                val res = executeOnce(request.base, request, includeRouter = true)
                status = res.first; text = res.second
            } catch (e: IOException) {
                primaryError = e
            }

            // If gateway.kugou.com failed with a transport error or HTTP 5xx, fall back directly to the routed KuGou host
            val shouldFallback = (primaryError != null || status >= 500) &&
                request.base == GATEWAY && router.isNotBlank() && KugouTls.isKugouHost(router)
            if (shouldFallback) {
                try {
                    val direct = executeOnce("https://$router", request, includeRouter = false)
                    if (direct.first in 200..299) {
                        status = direct.first; text = direct.second; primaryError = null
                    }
                } catch (_: IOException) {
                    // Keep primaryError / status
                }
            }

            if (primaryError != null) throw primaryError
            if (status !in 200..299) {
                val kind = if (status in 400..499) FailureKind.API else FailureKind.NETWORK
                throw Failure(kind, request.path, status.toLong(), "酷狗接口返回 HTTP $status")
            }
            return runCatching { JsonParser.parseString(text).asJsonObject }
                .getOrElse { throw Failure(FailureKind.PROTOCOL, request.path, detail = "酷狗响应不是有效 JSON") }
        }
    }
}
