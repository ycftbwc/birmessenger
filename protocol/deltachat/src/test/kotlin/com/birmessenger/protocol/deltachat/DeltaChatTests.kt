package com.birmessenger.protocol.deltachat

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory

class DeltaChatTests {
    @Test
    fun parsesDcAccountLoginAndSecureJoinUris() {
        val acc = DeltaChatUriParser.parse("dcaccount:nine.testrun.org")
        assertTrue(acc is DeltaChatUri.Account && acc.host == "nine.testrun.org")

        val login = DeltaChatUriParser.parse("dclogin:alice@example.org/?p=secret&v=1")
        assertTrue(login is DeltaChatUri.Login && login.email == "alice@example.org")

        val fpr = "A1B2C3D4E5F60718293A4B5C6D7E8F9012345678"
        val sj = DeltaChatUriParser.parse("OPENPGP4FPR:$fpr#a=alice%40example.org&n=Alice&i=inv&s=auth")
        assertTrue(sj is DeltaChatUri.SecureJoin)
        sj as DeltaChatUri.SecureJoin
        assertEquals(fpr, sj.fingerprint)
        assertEquals("alice@example.org", sj.address)
        assertEquals("Alice", sj.name)
    }

    @Test
    fun serializesJsonRpcRequestAndResponse() {
        val req = RpcRequest(id = 7L, method = "get_info", params = listOf(JsonPrimitive(1)))
        val encoded = Json.encodeToString(req)
        assertTrue(encoded.contains("\"method\":\"get_info\""))
        val decoded = Json.decodeFromString<RpcResponse>("{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":42}")
        assertEquals(7L, decoded.id)
        assertNull(decoded.error)
    }

    @Test
    fun enforcesWebxdcOfflineSandboxAndPreventsTraversal() {
        assertTrue(WebxdcSecurityPolicy.isBlockedExternalUrl("https://evil.example/tracker.js"))
        assertTrue(WebxdcSecurityPolicy.isBlockedExternalUrl("http://127.0.0.1:8080/api"))
        assertFalse(WebxdcSecurityPolicy.isBlockedExternalUrl("data:text/plain;base64,QQ=="))

        val dir = createTempDirectory("webxdc_test").toFile()
        try {
            val index = File(dir, "index.html").apply { writeText("<h1>ok</h1>") }
            assertNotNull(WebxdcSecurityPolicy.resolveSafeAsset(dir, "/index.html"))
            assertEquals(index.canonicalFile, WebxdcSecurityPolicy.resolveSafeAsset(dir, "index.html"))
            assertNull(WebxdcSecurityPolicy.resolveSafeAsset(dir, "../../etc/passwd"))

            val xdc = File(dir, "app.xdc")
            ZipOutputStream(FileOutputStream(xdc)).use { zos ->
                zos.putNextEntry(ZipEntry("index.html"))
                zos.write("<h1>xdc</h1>".toByteArray())
                zos.closeEntry()
            }
            val extracted = WebxdcZipExtractor.extractSafely(xdc, File(dir, "out")).getOrThrow()
            assertTrue(File(extracted, "index.html").isFile)
            val shim = WebxdcZipExtractor.buildWebxdcShimJs("alice@example.org", "Alice")
            assertTrue(shim.contains("window.webxdc"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
