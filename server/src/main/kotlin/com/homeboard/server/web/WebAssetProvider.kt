package com.homeboard.server.web

import java.io.InputStream

data class WebAsset(
    val bytes: ByteArray,
    val contentType: String,
)

interface WebAssetProvider {
    fun open(relativePath: String): WebAsset?
}

object EmptyWebAssetProvider : WebAssetProvider {
    override fun open(relativePath: String): WebAsset? = null
}

object ContentTypeResolver {
    fun fromPath(path: String): String {
        return when (path.substringAfterLast('.', "").lowercase()) {
            "html" -> "text/html; charset=utf-8"
            "js", "mjs" -> "application/javascript; charset=utf-8"
            "css" -> "text/css; charset=utf-8"
            "json" -> "application/json; charset=utf-8"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "ico" -> "image/x-icon"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            else -> "application/octet-stream"
        }
    }

    fun sanitizeRelativePath(raw: String): String? {
        val trimmed = raw.trim().removePrefix("/")
        if (trimmed.isEmpty()) return "index.html"
        if (trimmed.contains("..") || trimmed.contains("\\") || trimmed.contains('\u0000')) {
            return null
        }
        return trimmed
    }
}
