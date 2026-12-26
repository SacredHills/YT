package io.github.sacredhills.mytube

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import io.github.sacredhills.mytube.core.Chunks

/** Reads YouTube's video files in short ranges; everything else is passed straight through. */
@OptIn(UnstableApi::class)
class ChunkedDataSource(private val upstream: DataSource) : DataSource {
    private var spec: DataSpec? = null
    private var chunks: Chunks? = null
    private var done = false

    class Factory(private val upstream: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = ChunkedDataSource(upstream.createDataSource())
    }

    override fun addTransferListener(transferListener: TransferListener) =
        upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        chunks = null
        done = false
        // Only whole video files: live playlists and other sites are read as usual.
        val file = dataSpec.uri.host.orEmpty().endsWith("googlevideo.com") &&
            dataSpec.uri.path.orEmpty().startsWith("/videoplayback")
        if (!file) return upstream.open(dataSpec)

        spec = dataSpec
        val plan = Chunks(dataSpec.position, dataSpec.length, CHUNK)
        chunks = plan
        if (!openNext()) return 0
        if (dataSpec.length != C.LENGTH_UNSET.toLong()) return dataSpec.length
        return if (plan.size >= 0) plan.size - dataSpec.position else C.LENGTH_UNSET.toLong()
    }

    private fun openNext(): Boolean {
        val plan = chunks ?: return false
        val range = plan.next() ?: return false.also { done = true }
        upstream.open(spec!!.buildUpon().setPosition(range.position).setLength(range.length).build())
        // The first answer says how big the whole file is: "bytes 0-999/12345".
        upstream.responseHeaders.entries.firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
            ?.value?.firstOrNull()?.substringAfterLast('/')?.toLongOrNull()?.let { plan.size = it }
        return true
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val plan = chunks ?: return upstream.read(buffer, offset, length)
        if (length == 0) return 0
        while (!done) {
            val count = upstream.read(buffer, offset, length)
            if (count != C.RESULT_END_OF_INPUT) {
                plan.read(count)
                return count
            }
            upstream.close()
            openNext().also { if (!it) done = true }
        }
        return C.RESULT_END_OF_INPUT
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() = upstream.close()

    private companion object { const val CHUNK = 2L * 1024 * 1024 }
}
