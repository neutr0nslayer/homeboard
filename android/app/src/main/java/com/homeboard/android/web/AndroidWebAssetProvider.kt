package com.homeboard.android.web

import android.content.res.AssetManager
import com.homeboard.server.web.ContentTypeResolver
import com.homeboard.server.web.WebAsset
import com.homeboard.server.web.WebAssetProvider

class AndroidWebAssetProvider(
    private val assetManager: AssetManager,
    private val rootDir: String = "web",
) : WebAssetProvider {
    override fun open(relativePath: String): WebAsset? {
        val safePath = ContentTypeResolver.sanitizeRelativePath(relativePath) ?: return null
        val fullPath = "$rootDir/$safePath"
        return runCatching {
            assetManager.open(fullPath).use { stream ->
                WebAsset(
                    bytes = stream.readBytes(),
                    contentType = ContentTypeResolver.fromPath(safePath),
                )
            }
        }.getOrNull()
    }
}
