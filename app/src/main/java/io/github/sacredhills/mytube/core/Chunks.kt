package io.github.sacredhills.mytube.core

/**
 * Splits one long read of a file into short requests. YouTube's video servers can slow an
 * open-ended request to a crawl, while short ranges arrive at full speed.
 *
 * [length] and [size] (of the whole file) are -1 when unknown.
 */
class Chunks(private var position: Long, private val length: Long, private val chunk: Long) {
    private val end = if (length < 0) -1L else position + length
    var size = -1L
    private var asked = 0L
    private var got = 0L

    data class Range(val position: Long, val length: Long)

    /** The next range to request, or null when there is nothing left. */
    fun next(): Range? {
        // A short answer to the last request means the file ended there.
        if (got < asked) return null
        val stop = listOf(end, size).filter { it >= 0 }.minOrNull()
        val wanted = if (stop == null) chunk else minOf(chunk, stop - position)
        if (wanted <= 0) return null
        asked = wanted
        got = 0
        return Range(position, wanted)
    }

    fun read(count: Int) {
        position += count
        got += count
    }
}
