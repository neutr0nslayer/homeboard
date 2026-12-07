package com.homeboard.server.ical

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL

sealed class FetchResult {
    data class Success(
        val body: String,
        val etag: String?,
        val lastModified: String?,
    ) : FetchResult()

    data object NotModified : FetchResult()

    data class Failure(val code: String, val safeMessage: String) : FetchResult()
}

interface IcalFeedFetcher {
    fun fetch(
        url: String,
        allowInsecureHttp: Boolean,
        etag: String? = null,
        lastModified: String? = null,
    ): FetchResult
}

object IcalUrlValidator {
    private val BLOCKED_HOSTNAMES = setOf(
        "localhost",
        "localhost.localdomain",
        "metadata.google.internal",
        "metadata.goog",
        "instance-data",
    )

    fun validate(
        rawUrl: String,
        allowInsecureHttp: Boolean,
        dnsResolver: (String) -> List<InetAddress> = { host -> InetAddress.getAllByName(host).toList() },
    ): String? {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull()
            ?: return "Invalid feed URL format."
        val scheme = uri.scheme?.lowercase()
        if (scheme == "http" && !allowInsecureHttp) {
            return "HTTPS is required for external calendar feeds unless insecure HTTP is explicitly allowed."
        }
        if (scheme != "https" && scheme != "http") {
            return "Only HTTPS (or explicitly allowed HTTP) URLs are supported."
        }
        val host = uri.host?.trim()?.lowercase()
        if (host.isNullOrEmpty()) {
            return "Feed URL must include a valid host."
        }
        if (host in BLOCKED_HOSTNAMES || host.endsWith(".localhost") || host.endsWith(".local")) {
            return "Access to local or metadata hosts is blocked."
        }
        val addresses = runCatching { dnsResolver(host) }.getOrNull()
            ?: return "Unable to resolve feed host."
        if (addresses.isEmpty()) {
            return "Unable to resolve feed host."
        }
        for (addr in addresses) {
            if (isDisallowedAddress(addr)) {
                return "Access to private, loopback, or link-local network addresses is blocked."
            }
        }
        return null
    }

    fun isDisallowedAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
        ) {
            return true
        }
        if (addr is Inet4Address) {
            val b = addr.address
            val b0 = b[0].toInt() and 0xFF
            val b1 = b[1].toInt() and 0xFF
            // 100.64.0.0/10 (CGNAT), 169.254.0.0/16 (link-local/cloud metadata), 0.0.0.0/8
            if (b0 == 0 || (b0 == 100 && b1 in 64..127) || (b0 == 169 && b1 == 254)) {
                return true
            }
        }
        if (addr is Inet6Address) {
            val b = addr.address
            val firstByte = b[0].toInt() and 0xFF
            // Unique local addresses fc00::/7
            if ((firstByte and 0xFE) == 0xFC) {
                return true
            }
        }
        return false
    }
}

class HttpIcalFeedFetcher(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 15_000,
    private val maxResponseBytes: Int = 5 * 1024 * 1024,
    private val maxRedirects: Int = 3,
    private val dnsResolver: (String) -> List<InetAddress> = { host -> InetAddress.getAllByName(host).toList() },
) : IcalFeedFetcher {
    override fun fetch(
        url: String,
        allowInsecureHttp: Boolean,
        etag: String?,
        lastModified: String?,
    ): FetchResult {
        var currentUrl = url.trim()
        var redirects = 0

        while (true) {
            val validationError = IcalUrlValidator.validate(currentUrl, allowInsecureHttp, dnsResolver)
            if (validationError != null) {
                return FetchResult.Failure("SSRF_BLOCKED", validationError)
            }

            val conn = runCatching { URL(currentUrl).openConnection() as HttpURLConnection }.getOrElse {
                return FetchResult.Failure("FETCH_ERROR", "Unable to open connection to calendar feed.")
            }

            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = connectTimeoutMs
                conn.readTimeout = readTimeoutMs
                conn.requestMethod = "GET"
                conn.setRequestProperty("Accept", "text/calendar, text/plain;q=0.9, */*;q=0.1")
                conn.setRequestProperty("User-Agent", "HomeBoard-iCal-Sync/1.0")
                if (!etag.isNullOrBlank()) {
                    conn.setRequestProperty("If-None-Match", etag)
                }
                if (!lastModified.isNullOrBlank()) {
                    conn.setRequestProperty("If-Modified-Since", lastModified)
                }

                val status = conn.responseCode
                if (status == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    return FetchResult.NotModified
                }

                if (status in listOf(301, 302, 303, 307, 308)) {
                    if (redirects >= maxRedirects) {
                        return FetchResult.Failure("TOO_MANY_REDIRECTS", "Calendar feed exceeded maximum redirect limit ($maxRedirects).")
                    }
                    val location = conn.getHeaderField("Location")
                        ?: return FetchResult.Failure("INVALID_REDIRECT", "Calendar feed returned a redirect without a target.")
                    val resolved = runCatching { URI(currentUrl).resolve(location).toString() }.getOrNull()
                        ?: return FetchResult.Failure("INVALID_REDIRECT", "Calendar feed returned an invalid redirect target.")
                    currentUrl = resolved
                    redirects++
                    continue
                }

                if (status !in 200..299) {
                    return FetchResult.Failure("HTTP_ERROR", "Calendar feed returned HTTP status $status.")
                }

                val contentLength = conn.contentLengthLong
                if (contentLength > maxResponseBytes) {
                    return FetchResult.Failure(
                        "RESPONSE_TOO_LARGE",
                        "Calendar feed response exceeds maximum allowed size (${maxResponseBytes / (1024 * 1024)} MB).",
                    )
                }

                val body = conn.inputStream.use { input ->
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        total += read
                        if (total > maxResponseBytes) {
                            return FetchResult.Failure(
                                "RESPONSE_TOO_LARGE",
                                "Calendar feed response exceeds maximum allowed size.",
                            )
                        }
                        out.write(buffer, 0, read)
                    }
                    out.toString(Charsets.UTF_8.name())
                }

                return FetchResult.Success(
                    body = body,
                    etag = conn.getHeaderField("ETag"),
                    lastModified = conn.getHeaderField("Last-Modified"),
                )
            } catch (_: SocketTimeoutException) {
                return FetchResult.Failure("TIMEOUT", "Calendar feed request timed out.")
            } catch (_: Exception) {
                return FetchResult.Failure("FETCH_ERROR", "Failed to fetch calendar feed.")
            } finally {
                conn.disconnect()
            }
        }
    }
}
