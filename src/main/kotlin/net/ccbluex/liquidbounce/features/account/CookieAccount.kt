/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Copyright (c) 2015 - 2026 CCBlueX
 *
 * LiquidBounce is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * LiquidBounce is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with LiquidBounce. If not, see <https://www.gnu.org/licenses/>.
 */

package net.ccbluex.liquidbounce.features.account

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mojang.authlib.GameProfile
import com.mojang.util.UndashedUuid
import net.ccbluex.liquidbounce.config.gson.util.string
import net.raphimc.minecraftauth.java.model.MinecraftToken
import net.raphimc.minecraftauth.java.request.MinecraftProfileRequest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * A premium Microsoft/Minecraft account authenticated via exported Microsoft browser cookies.
 *
 * Supports:
 * - Netscape `cookies.txt` (7 tab-separated columns, with or without `#HttpOnly_` prefix)
 * - JSON cookie arrays (`[{"name":"...","value":"...","domain":"..."}]`)
 * - Raw HTTP `Cookie` header (`name1=value1; name2=value2`)
 *
 * Exchanges cookies through Xbox Live SISU -> XSTS (`rp://api.minecraftservices.com/`) ->
 * Minecraft Services `login_with_xbox` -> Minecraft profile lookup.
 */
class CookieAccount(
    private var rawCookies: String = "",
    private var cachedToken: String = "",
) : MinecraftAccount(AccountService.COOKIE) {

    @Suppress("unused")
    constructor() : this("", "")

    override fun refresh() {
        // 1) Try existing cached Minecraft access token first if present
        if (cachedToken.isNotBlank()) {
            val reused = runCatching {
                val tok = MinecraftToken(Long.MAX_VALUE, "Bearer", cachedToken)
                val mcProf = minecraftAuthHttpClient.executeAndHandle(MinecraftProfileRequest(tok))
                username = mcProf.name
                profile = GameProfile(mcProf.id, mcProf.name)
            }
            if (reused.isSuccess) return
        }

        // 2) Full cookie -> SISU -> Xbox Live / XSTS -> Minecraft token exchange
        require(rawCookies.isNotBlank()) { "Cookie data is empty" }
        val result = exchangeCookiesForMinecraft(rawCookies)
        cachedToken = result.accessToken
        username = result.profile.name
        profile = result.profile
    }

    protected override fun acquireAccessToken(): String {
        if (cachedToken.isBlank()) {
            refresh()
        }
        return cachedToken
    }

    override fun toRawJson(json: JsonObject) = json.run {
        writeProfile()
        addProperty("cookies", rawCookies)
        if (cachedToken.isNotBlank()) {
            addProperty("accessToken", cachedToken)
        }
    }

    override fun fromRawJson(json: JsonObject) = json.run {
        readProfile()
        rawCookies = string("cookies").orEmpty()
        cachedToken = string("accessToken").orEmpty()
    }

    data class AuthResult(
        val accessToken: String,
        val profile: GameProfile,
    )

    companion object {
        private const val SISU_AUTH_URL =
            "https://sisu.xboxlive.com/connect/XboxLive/?state=login" +
                "&cobrandId=8058f65d-ce06-4c30-9559-473c9275a65d" +
                "&tid=896928775" +
                "&ru=https://www.minecraft.net/en-us/login" +
                "&aid=1142970254"

        private const val MC_LOGIN_WITH_XBOX_URL = "https://api.minecraftservices.com/authentication/login_with_xbox"
        private const val MC_PROFILE_URL = "https://api.minecraftservices.com/minecraft/profile"

        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val httpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .build()
        }

        private data class ParsedCookie(val name: String, val value: String, val domain: String)

        private fun parseCookies(raw: String): List<ParsedCookie> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return emptyList()

            // A) JSON cookie array export (e.g. Cookie-Editor / EditThisCookie)
            if (trimmed.startsWith("[")) {
                val parsed = runCatching {
                    val arr = JsonParser.parseString(trimmed).asJsonArray
                    buildList {
                        for (el in arr) {
                            if (!el.isJsonObject) continue
                            val obj = el.asJsonObject
                            val name = obj.get("name")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                            val value = obj.get("value")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                            val domain = obj.get("domain")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                            if (name.isNotEmpty() && value.isNotEmpty()) {
                                add(ParsedCookie(name, value, domain.ifEmpty { ".live.com" }))
                            }
                        }
                    }
                }.getOrDefault(emptyList())
                if (parsed.isNotEmpty()) return parsed
            }

            // B) Netscape cookies.txt (7 tab-separated columns)
            val netscape = ArrayList<ParsedCookie>()
            for (rawLine in trimmed.lineSequence()) {
                var line = rawLine.trim()
                if (line.isEmpty()) continue
                if (line.startsWith("#HttpOnly_")) {
                    line = line.removePrefix("#HttpOnly_")
                } else if (line.startsWith("#")) {
                    continue
                }
                val parts = line.split('\t')
                if (parts.size >= 7) {
                    val domain = parts[0].trim()
                    val name = parts[5].trim()
                    val value = parts[6].trim()
                    if (name.isNotEmpty() && value.isNotEmpty()) {
                        netscape.add(ParsedCookie(name, value, domain))
                    }
                }
            }
            if (netscape.isNotEmpty()) return netscape

            // C) Raw HTTP Cookie header: "a=b; c=d" (supports optional leading "Cookie:")
            val headerStr = trimmed.removePrefix("Cookie:").removePrefix("cookie:").trim()
            val headerCookies = ArrayList<ParsedCookie>()
            for (pair in headerStr.split(';')) {
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                val name = pair.substring(0, eq).trim()
                val value = pair.substring(eq + 1).trim()
                if (name.isNotEmpty() && value.isNotEmpty()) {
                    headerCookies.add(ParsedCookie(name, value, ""))
                }
            }
            return headerCookies
        }

        private fun cookieMatchesHost(cookie: ParsedCookie, host: String): Boolean {
            if (cookie.domain.isEmpty()) return true
            val d = cookie.domain.lowercase().trimStart('.')
            val h = host.lowercase()
            return h == d || h.endsWith(".$d")
        }

        private fun buildCookieHeader(cookies: MutableMap<String, ParsedCookie>, host: String): String =
            cookies.values
                .filter { cookieMatchesHost(it, host) }
                .joinToString("; ") { "${it.name}=${it.value}" }

        private fun mergeSetCookies(
            cookies: MutableMap<String, ParsedCookie>,
            setCookieHeaders: List<String>,
            host: String,
        ) {
            for (header in setCookieHeaders) {
                val firstPart = header.substringBefore(';').trim()
                val eq = firstPart.indexOf('=')
                if (eq <= 0) continue
                val name = firstPart.substring(0, eq).trim()
                val value = firstPart.substring(eq + 1).trim()
                if (name.isEmpty()) continue
                if (value.isEmpty() || value.equals("deleted", ignoreCase = true)) {
                    cookies.remove("$host|$name")
                } else {
                    cookies["$host|$name"] = ParsedCookie(name, value, host)
                }
            }
        }

        private fun extractParam(url: String, key: String): String? {
            val idx = url.indexOf("$key=")
            if (idx < 0) return null
            val start = idx + key.length + 1
            val end = url.indexOfAny(charArrayOf('&', '#'), start).let { if (it < 0) url.length else it }
            return url.substring(start, end)
        }

        private fun decodeSisuAccessToken(base64Token: String): Pair<String, String> {
            val padded = base64Token.replace('-', '+').replace('_', '/').let {
                val rem = it.length % 4
                if (rem == 0) it else it + "=".repeat(4 - rem)
            }
            val decoded = String(Base64.getDecoder().decode(padded), Charsets.UTF_8)
            val root = JsonParser.parseString(decoded)

            // Format 1: JSON array of XSTS claims (standard SISU redirect payload)
            if (root.isJsonArray) {
                var bestUhs: String? = null
                var bestToken: String? = null
                for (el in root.asJsonArray) {
                    if (!el.isJsonObject) continue
                    val obj = el.asJsonObject
                    val item2 = obj.getAsJsonObject("Item2") ?: obj
                    val item1 = obj.get("Item1")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                    val token = item2.get("Token")?.takeIf { !it.isJsonNull }?.asString ?: continue
                    val xui = item2.getAsJsonObject("DisplayClaims")?.getAsJsonArray("xui") ?: continue
                    if (xui.size() == 0) continue
                    val uhs = xui[0].asJsonObject.get("uhs")?.takeIf { !it.isJsonNull }?.asString ?: continue
                    if (item1.contains("minecraftservices", ignoreCase = true)) {
                        return uhs to token
                    }
                    if (bestToken == null) {
                        bestUhs = uhs
                        bestToken = token
                    }
                }
                if (bestUhs != null && bestToken != null) {
                    return bestUhs to bestToken
                }
            } else if (root.isJsonObject) {
                val obj = root.asJsonObject
                val token = obj.get("Token")?.takeIf { !it.isJsonNull }?.asString
                val uhs = obj.getAsJsonObject("DisplayClaims")?.getAsJsonArray("xui")
                    ?.takeIf { it.size() > 0 }?.get(0)?.asJsonObject
                    ?.get("uhs")?.takeIf { !it.isJsonNull }?.asString
                if (uhs != null && token != null) {
                    return uhs to token
                }
            }
            error("Failed to extract XSTS token from SISU accessToken payload")
        }

        fun exchangeCookiesForMinecraft(raw: String): AuthResult {
            val initial = parseCookies(raw)
            require(initial.isNotEmpty()) {
                "Could not parse any cookies (expected Netscape cookies.txt, JSON array, or name=value header)"
            }

            val jar = LinkedHashMap<String, ParsedCookie>()
            for (c in initial) {
                val key = "${c.domain.ifEmpty { "*" }}|${c.name}"
                jar[key] = c
            }

            // Follow SISU redirect chain manually to capture accessToken and update cookies per host
            var currentUrl = SISU_AUTH_URL
            var sisuToken: String? = null
            for (hop in 0 until 14) {
                val uri = URI(currentUrl)
                val host = uri.host ?: error("Invalid redirect URL: $currentUrl")
                val cookieHdr = buildCookieHeader(jar, host)
                val reqBuilder = Request.Builder()
                    .url(currentUrl)
                    .get()
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9")
                if (cookieHdr.isNotEmpty()) {
                    reqBuilder.header("Cookie", cookieHdr)
                }

                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    mergeSetCookies(jar, resp.headers("Set-Cookie"), host)
                    val location = resp.header("Location")
                    if (location != null) {
                        val absLoc = if (location.startsWith("http")) {
                            location
                        } else {
                            uri.resolve(location).toString()
                        }
                        val found = extractParam(absLoc, "accessToken")
                        if (!found.isNullOrBlank()) {
                            sisuToken = found
                        } else {
                            currentUrl = absLoc
                        }
                    } else {
                        val bodyStr = resp.body.string()
                        val errMatch = extractParam(currentUrl, "error_description")
                            ?: extractParam(currentUrl, "error")
                        if (!errMatch.isNullOrBlank()) {
                            error("Microsoft rejected cookies: ${errMatch.replace('+', ' ')}")
                        }
                        if (bodyStr.contains("id=\"i0116\"") || bodyStr.contains("Sign in to your Microsoft account")) {
                            error("Cookies expired or invalid (Microsoft prompted for sign-in)")
                        }
                        if (bodyStr.contains("accessToken=")) {
                            sisuToken = extractParam(bodyStr, "accessToken")
                        }
                    }
                }
                if (sisuToken != null) break
            }

            val finalSisu = sisuToken
                ?: error("Did not receive accessToken from Xbox Live SISU (cookies may be expired or missing __Host-MSAAUTHP / MSPOK)")

            val (uhs, xstsToken) = decodeSisuAccessToken(finalSisu)

            // Exchange XSTS token for Minecraft Java access token
            val loginJson = JsonObject().apply {
                addProperty("identityToken", "XBL3.0 x=$uhs;$xstsToken")
            }
            val mcToken = httpClient.newCall(
                Request.Builder()
                    .url(MC_LOGIN_WITH_XBOX_URL)
                    .post(loginJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "application/json")
                    .build(),
            ).execute().use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) {
                    error("Minecraft login_with_xbox failed (HTTP ${resp.code}): ${body.take(180)}")
                }
                val obj = JsonParser.parseString(body).asJsonObject
                obj.get("access_token")?.takeIf { !it.isJsonNull }?.asString
                    ?: error("Minecraft login response missing access_token")
            }

            // Fetch Minecraft profile (real username & UUID)
            val profile = httpClient.newCall(
                Request.Builder()
                    .url(MC_PROFILE_URL)
                    .get()
                    .header("Authorization", "Bearer $mcToken")
                    .header("User-Agent", USER_AGENT)
                    .build(),
            ).execute().use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) {
                    error("Failed to fetch Minecraft profile (HTTP ${resp.code}): account may not own Minecraft Java Edition")
                }
                val obj = JsonParser.parseString(body).asJsonObject
                val id = obj.get("id")?.takeIf { !it.isJsonNull }?.asString
                    ?: error("Minecraft profile response missing id")
                val name = obj.get("name")?.takeIf { !it.isJsonNull }?.asString
                    ?: error("Minecraft profile response missing name")
                GameProfile(UndashedUuid.fromStringLenient(id), name)
            }

            return AuthResult(mcToken, profile)
        }
    }
}
