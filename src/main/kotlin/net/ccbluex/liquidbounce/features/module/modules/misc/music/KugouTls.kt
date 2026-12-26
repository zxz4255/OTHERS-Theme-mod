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

package net.ccbluex.liquidbounce.features.module.modules.misc.music

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.zip.GZIPInputStream
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Strict composite TLS trust helper for KuGou HTTPS endpoints (`*.kugou.com`, `*.kgimg.com`).
 *
 * KuGou's TLS leaf certificates are issued by `GlobalSign GCC R46 OV TLS CA 2025` chaining to
 * `GlobalSign Root R46`. Some Android / launcher-bundled OpenJDK truststores omit GlobalSign Root R46,
 * causing immediate `SSLHandshakeException` ("网络错误") while NetEase/Bilibili continue working.
 *
 * This helper keeps FULL X.509 certificate chain, expiry, and hostname verification enabled by
 * combining the platform's default JVM `X509TrustManager` with the official GlobalSign Root R46
 * and GlobalSign Root CA - R3 root certificates.
 */
internal object KugouTls {

    // Official Mozilla/Debian truststore PEM: CN=GlobalSign Root R46, O=GlobalSign nv-sa, C=BE
    // SHA-256: 4F:A3:12:6D:8D:3A:11:D1:C4:85:5A:4F:80:7C:BA:D6:CF:91:9D:3A:5A:88:B0:3B:EA:2C:63:72:D9:3C:40:C9
    private const val GLOBALSIGN_ROOT_R46_PEM =
        "-----BEGIN CERTIFICATE-----\n" +
        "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\n" +
        "-----END CERTIFICATE-----\n"

    // Official Mozilla/Debian truststore PEM: CN=GlobalSign, O=GlobalSign, OU=GlobalSign Root CA - R3
    // SHA-256: CB:B5:22:D7:B7:F1:27:AD:6A:01:13:86:5B:DF:1C:D4:10:2E:7D:07:59:AF:63:5A:7C:F4:72:0D:C9:63:C5:3B
    private const val GLOBALSIGN_ROOT_R3_PEM =
        "-----BEGIN CERTIFICATE-----\n" +
        "MIIDXzCCAkegAwIBAgILBAAAAAABIVhTCKIwDQYJKoZIhvcNAQELBQAwTDEgMB4G\n" +
        "A1UECxMXR2xvYmFsU2lnbiBSb290IENBIC0gUjMxEzARBgNVBAoTCkdsb2JhbFNp\n" +
        "Z24xEzARBgNVBAMTCkdsb2JhbFNpZ24wHhcNMDkwMzE4MTAwMDAwWhcNMjkwMzE4\n" +
        "MTAwMDAwWjBMMSAwHgYDVQQLExdHbG9iYWxTaWduIFJvb3QgQ0EgLSBSMzETMBEG\n" +
        "A1UEChMKR2xvYmFsU2lnbjETMBEGA1UEAxMKR2xvYmFsU2lnbjCCASIwDQYJKoZI\n" +
        "hvcNAQEBBQADggEPADCCAQoCggEBAMwldpB5BngiFvXAg7aEyiie/QV2EcWtiHL8\n" +
        "RgJDx7KKnQRfJMsuS+FggkbhUqsMgUdwbN1k0ev1LKMPgj0MK66X17YUhhB5uzsT\n" +
        "gHeMCOFJ0mpiLx9e+pZo34knlTifBtc+ycsmWQ1z3rDI6SYOgxXG71uL0gRgykmm\n" +
        "KPZpO/bLyCiR5Z2KYVc3rHQU3HTgOu5yLy6c+9C7v/U9AOEGM+iCK65TpjoWc4zd\n" +
        "QQ4gOsC0p6Hpsk+QLjJg6VfLuQSSaGjlOCZgdbKfd/+RFO+uIEn8rUAVSNECMWEZ\n" +
        "XriX7613t2Saer9fwRPvm2L7DWzgVGkWqQPabumDk3F2xmmFghcCAwEAAaNCMEAw\n" +
        "DgYDVR0PAQH/BAQDAgEGMA8GA1UdEwEB/wQFMAMBAf8wHQYDVR0OBBYEFI/wS3+o\n" +
        "LkUkrk1Q+mOai97i3Ru8MA0GCSqGSIb3DQEBCwUAA4IBAQBLQNvAUKr+yAzv95ZU\n" +
        "RUm7lgAJQayzE4aGKAczymvmdLm6AC2upArT9fHxD4q/c2dKg8dEe3jgr25sbwMp\n" +
        "jjM5RcOO5LlXbKr8EpbsU8Yt5CRsuZRj+9xTaGdWPoO4zzUhw8lo/s7awlOqzJCK\n" +
        "6fBdRoyV3XpYKBovHd7NADdBj+1EbddTKJd+82cEHhXXipa0095MJ6RMG3NzdvQX\n" +
        "mcIfeg7jLQitChws/zyrVQ4PkX4268NXSb7hLi18YIvDQVETI53O9zJrlAGomecs\n" +
        "Mx86OyXShkDOOyyGeMlhLxS67ttVb9+E7gUJTb0o2HLO02JQZR7rkpeDMdmztcpH\n" +
        "WD9f\n" +
        "-----END CERTIFICATE-----\n"

    private val socketFactory: SSLSocketFactory? by lazy {
        runCatching { buildCompositeSocketFactory() }.getOrNull()
    }

    private fun buildCompositeSocketFactory(): SSLSocketFactory {
        val defaultFactory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(null as KeyStore?)
        }
        val defaultTm = defaultFactory.trustManagers.filterIsInstance<X509TrustManager>().first()

        val cf = CertificateFactory.getInstance("X.509")
        val extraStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
        val r46 = cf.generateCertificate(ByteArrayInputStream(GLOBALSIGN_ROOT_R46_PEM.toByteArray(StandardCharsets.US_ASCII)))
        val r3 = cf.generateCertificate(ByteArrayInputStream(GLOBALSIGN_ROOT_R3_PEM.toByteArray(StandardCharsets.US_ASCII)))
        extraStore.setCertificateEntry("globalsign-root-r46", r46)
        extraStore.setCertificateEntry("globalsign-root-r3", r3)

        val extraFactory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(extraStore)
        }
        val extraTm = extraFactory.trustManagers.filterIsInstance<X509TrustManager>().first()

        val compositeTm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) {
                defaultTm.checkClientTrusted(chain, authType)
            }

            override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
                try {
                    defaultTm.checkServerTrusted(chain, authType)
                } catch (primaryError: CertificateException) {
                    try {
                        extraTm.checkServerTrusted(chain, authType)
                    } catch (_: CertificateException) {
                        throw primaryError
                    }
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> =
                defaultTm.acceptedIssuers + extraTm.acceptedIssuers
        }

        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf(compositeTm), null)
        return ctx.socketFactory
    }

    fun isKugouHost(host: String): Boolean {
        val lower = host.lowercase()
        return lower == "kugou.com" || lower.endsWith(".kugou.com") ||
            lower == "kgimg.com" || lower.endsWith(".kgimg.com")
    }

    /**
     * Configures strict composite GlobalSign-R46-aware TLS for HTTPS connections to KuGou domains.
     */
    fun configure(connection: HttpURLConnection, alwaysApply: Boolean = false) {
        if (connection !is HttpsURLConnection) return
        if (!alwaysApply) {
            val host = runCatching { connection.url.host }.getOrDefault("")
            if (!isKugouHost(host)) return
        }
        socketFactory?.let { connection.sslSocketFactory = it }
    }

    /**
     * Reads an HTTP response body (supporting transparent gzip decompression and bounded size).
     */
    fun readResponseText(connection: HttpURLConnection, maxBytes: Int = 2 * 1024 * 1024): String {
        val status = connection.responseCode
        val rawStream: InputStream = (if (status in 200..299) connection.inputStream else connection.errorStream)
            ?: return ""
        val isGzip = connection.contentEncoding?.contains("gzip", ignoreCase = true) == true
        val stream = if (isGzip) GZIPInputStream(rawStream) else rawStream
        return stream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) throw IOException("酷狗响应超过大小上限")
                out.write(buf, 0, read)
            }
            out.toString(StandardCharsets.UTF_8)
        }
    }

    fun briefIoCause(error: Throwable): String {
        val raw = error.message?.trim().orEmpty()
        val type = error.javaClass.simpleName
        return if (raw.isEmpty()) type else "$type: ${raw.take(80)}"
    }
}
