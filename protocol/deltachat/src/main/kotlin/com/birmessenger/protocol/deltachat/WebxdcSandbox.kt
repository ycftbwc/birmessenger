package com.birmessenger.protocol.deltachat

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.net.URLConnection

/**
 * Strict offline sandbox validator and Android WebView host for Webxdc (`.xdc`) mini-apps.
 * Blocks ALL network egress (http/https/ws/wss) and prevents directory traversal outside the app root.
 */
object WebxdcSecurityPolicy {
    fun isBlockedExternalUrl(url: String): Boolean {
        val lower = url.trim().lowercase()
        return lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("ws://") ||
            lower.startsWith("wss://") ||
            lower.startsWith("ftp://")
    }

    fun resolveSafeAsset(
        extractedRoot: File,
        requestPath: String,
    ): File? {
        val cleaned = requestPath.trimStart('/').substringBefore('?').substringBefore('#')
        if (cleaned.isEmpty() || cleaned.contains("..") || cleaned.contains('\u0000')) return null
        val rootCanonical = extractedRoot.canonicalFile
        val candidate = File(rootCanonical, cleaned).canonicalFile
        return if (candidate.path.startsWith(rootCanonical.path + File.separator) && candidate.isFile) {
            candidate
        } else {
            null
        }
    }
}

class WebxdcJsBridge(
    private val onSendUpdate: (String, String) -> Unit,
    private val onGetUpdates: (Long) -> String,
) {
    @JavascriptInterface
    fun sendStatusUpdate(
        payloadJson: String,
        description: String,
    ) {
        onSendUpdate(payloadJson, description)
    }

    @JavascriptInterface
    fun getStatusUpdates(lastKnownSerial: Long): String = onGetUpdates(lastKnownSerial)
}

object WebxdcSandboxConfigurator {
    @SuppressLint("SetJavaScriptEnabled")
    fun apply(
        webView: WebView,
        extractedRoot: File,
        bridge: WebxdcJsBridge,
    ) {
        webView.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            databaseEnabled = false
            domStorageEnabled = true
            setGeolocationEnabled(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            blockNetworkLoads = true
        }
        webView.addJavascriptInterface(bridge, "BirWebxdcHost")
        webView.webViewClient =
            object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest,
                ): WebResourceResponse {
                    val url = request.url.toString()
                    if (WebxdcSecurityPolicy.isBlockedExternalUrl(url) && !url.startsWith(LOCAL_ORIGIN)) {
                        return blockedResponse()
                    }
                    val path =
                        request.url.path
                            .orEmpty()
                            .ifBlank { "/index.html" }
                    val file = WebxdcSecurityPolicy.resolveSafeAsset(extractedRoot, path) ?: return blockedResponse()
                    val mime = URLConnection.guessContentTypeFromName(file.name) ?: "application/octet-stream"
                    return WebResourceResponse(mime, "UTF-8", FileInputStream(file))
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean = true
            }
    }

    private fun blockedResponse(): WebResourceResponse =
        WebResourceResponse(
            "text/plain",
            "UTF-8",
            HTTP_FORBIDDEN,
            "Forbidden",
            emptyMap(),
            ByteArrayInputStream(ByteArray(0)),
        )

    const val LOCAL_ORIGIN = "https://webxdc.local/"
    private const val HTTP_FORBIDDEN = 403
}

/**
 * Safely unpacks `.xdc` zip archives rejecting Zip-Slip (`../`) traversal entries.
 */
object WebxdcZipExtractor {
    fun extractSafely(
        xdcFile: File,
        targetDir: File,
    ): Result<File> =
        runCatching {
            val root = targetDir.canonicalFile.apply { mkdirs() }
            java.util.zip.ZipInputStream(FileInputStream(xdcFile)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val out = File(root, entry.name).canonicalFile
                    require(out.path.startsWith(root.path + File.separator)) {
                        "Blocked Zip-Slip path: ${entry.name}"
                    }
                    if (entry.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { fos -> zis.copyTo(fos) }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            root
        }

    fun buildWebxdcShimJs(
        selfAddr: String,
        selfName: String,
    ): String {
        val safeAddr = selfAddr.replace("'", "\\'")
        val safeName = selfName.replace("'", "\\'")
        return "window.webxdc = {" +
            "selfAddr: '$safeAddr', selfName: '$safeName'," +
            "sendUpdate: function(u, d) { window.BirWebxdcHost.sendStatusUpdate(JSON.stringify(u), d || ''); }," +
            "setUpdateListener: function(cb, serial) {" +
            " var list = JSON.parse(window.BirWebxdcHost.getStatusUpdates(serial || 0) || '[]');" +
            " list.forEach(cb);" +
            " return Promise.resolve(); }" +
            "};"
    }
}
