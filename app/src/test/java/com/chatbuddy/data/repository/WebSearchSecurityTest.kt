package com.chatbuddy.data.repository

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSearchSecurityTest {
    @Test
    fun externalHttpsValidationRejectsCleartextCredentialsAndInvalidUrls() {
        assertTrue("https://en.wikipedia.org/wiki/Kotlin".isSafeExternalHttps())
        assertFalse("http://example.com/page".isSafeExternalHttps())
        assertFalse("https://user:pass@example.com/page".isSafeExternalHttps())
        assertFalse("javascript:alert(1)".isSafeExternalHttps())
        assertFalse("".isSafeExternalHttps())
    }

    @Test
    fun deepWebScraperRejectsCleartextHttpUrlsWithoutMakingRequest() = runTest {
        var called = false
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                called = true
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("<html><body><p>Should not be fetched</p></body></html>".toResponseBody())
                    .build()
            }
            .build()
        val scraper = DeepWebScraper(client)

        val result = scraper.scrape("http://example.com/article")

        assertNull(result)
        assertFalse(called)
    }

    @Test(expected = WebResponseTooLargeException::class)
    fun readBoundedBodyRejectsPayloadsExceedingMaxBytes() {
        val request = Request.Builder().url("https://example.com").build()
        val response = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body("x".repeat(64).toResponseBody())
            .build()

        response.use { it.readBoundedBody(maxBytes = 32L) }
    }

    @Test
    fun readBoundedBodyAcceptsPayloadsWithinLimit() {
        val request = Request.Builder().url("https://example.com").build()
        val response = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body("hello chatbuddy".toResponseBody())
            .build()

        val text = response.use { it.readBoundedBody(maxBytes = 64L) }
        assertEquals("hello chatbuddy", text)
    }
}
