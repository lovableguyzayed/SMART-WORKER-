package com.example.update

import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The download must end in Failed, never in an exception that closes the app. */
class ApkDownloaderTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val apkType = "application/octet-stream".toMediaType()

    private fun downloader(interceptor: Interceptor) =
        ApkDownloader(OkHttpClient.Builder().addInterceptor(interceptor).build())

    private fun respond(code: Int, body: ResponseBody) = Interceptor { chain ->
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(code).message("test").body(body).build()
    }

    private fun run(interceptor: Interceptor, dir: File = tmp.root): List<DownloadState> = runBlocking {
        downloader(interceptor).download("https://example.com/app.apk", dir).toList()
    }

    @Test
    fun noInternet_endsInFailed() {
        val states = run(Interceptor { throw IOException("no network") })
        assertTrue(states.last() is DownloadState.Failed)
    }

    @Test
    fun connectionLostMidway_endsInFailed_andLeavesNoPartialFile() {
        val dropsAfterFirstRead = object : Source {
            private var sent = false
            override fun read(sink: Buffer, byteCount: Long): Long {
                if (sent) throw IOException("connection reset")
                sent = true
                sink.write(ByteArray(1024))
                return 1024
            }
            override fun timeout(): Timeout = Timeout.NONE
            override fun close() {}
        }
        val states = run(respond(200, dropsAfterFirstRead.buffer().asResponseBody(apkType, 4096)))
        assertTrue(states.any { it is DownloadState.Downloading && it.progress > 0f })
        assertTrue(states.last() is DownloadState.Failed)
        assertEquals(0, tmp.root.listFiles()!!.size)
    }

    @Test
    fun serverError_endsInFailed() {
        assertTrue(run(respond(404, "".toResponseBody(apkType))).last() is DownloadState.Failed)
    }

    @Test
    fun success_writesTheWholeFile() {
        val bytes = ByteArray(20_000) { it.toByte() }
        val done = run(respond(200, bytes.toResponseBody(apkType))).last() as DownloadState.Completed
        assertArrayEquals(bytes, File(done.apkPath).readBytes())
    }
}
