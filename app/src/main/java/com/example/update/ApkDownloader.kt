package com.example.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/**
 * Streams an APK to disk as a flow of [DownloadState]. A lost connection or a
 * full disk ends in [DownloadState.Failed], never in an exception, because the
 * collector runs in viewModelScope where an exception would close the app.
 */
class ApkDownloader(private val client: OkHttpClient) {

    fun download(apkUrl: String, dir: File): Flow<DownloadState> = flow {
        emit(DownloadState.Downloading(0f))
        clear(dir) // clean previous downloads

        val outFile = File(dir, "update-${System.currentTimeMillis()}.apk")
        val request = Request.Builder().url(apkUrl).get().build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                emit(DownloadState.Failed("Download failed (error ${response.code}). Tap Retry."))
                return@flow
            }
            val body = response.body ?: run {
                emit(DownloadState.Failed("Download failed. Tap Retry."))
                return@flow
            }
            val total = body.contentLength() // -1 when the server omits Content-Length
            var readSoFar = 0L

            body.byteStream().use { input ->
                outFile.outputStream().use { output ->
                    val buffer = ByteArray(8 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        readSoFar += read
                        val progress = if (total > 0) (readSoFar.toFloat() / total) else -1f
                        emit(DownloadState.Downloading(progress))
                    }
                    output.flush()
                }
            }
        }
        emit(DownloadState.Completed(outFile.absolutePath))
    }.catch {
        clear(dir) // never leave half an APK behind
        emit(DownloadState.Failed("Download stopped. Check your internet and free space, then tap Retry."))
    }.flowOn(Dispatchers.IO)

    private fun clear(dir: File) {
        dir.listFiles()?.forEach { it.delete() }
    }
}
