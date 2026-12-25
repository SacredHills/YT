package io.github.sacredhills.mytube

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException

data class Saved(val uri: Uri, val name: String, val isAudio: Boolean, val bytes: Long, val added: Long)

/** Finished downloads live in the phone's Movies/MyTube and Music/MyTube folders. */
object Library {
    private const val FOLDER = "MyTube"

    fun save(context: Context, file: File, isAudio: Boolean) {
        val resolver = context.contentResolver
        val collection =
            if (isAudio) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val root = if (isAudio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES
        val mime = when (file.extension.lowercase()) {
            "m4a" -> "audio/mp4"
            "webm" -> if (isAudio) "audio/webm" else "video/webm"
            "mkv" -> "video/x-matroska"
            "mp3" -> "audio/mpeg"
            "opus" -> "audio/ogg"
            else -> if (isAudio) "audio/mp4" else "video/mp4"
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$root/$FOLDER")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("Could not create the file")
        try {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: throw IOException("Could not write the file")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    fun list(context: Context): List<Saved> =
        (query(context, false) + query(context, true)).sortedByDescending { it.added }

    private fun query(context: Context, isAudio: Boolean): List<Saved> {
        val collection =
            if (isAudio) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val columns = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_ADDED,
        )
        val result = mutableListOf<Saved>()
        context.contentResolver.query(
            collection, columns,
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("%/$FOLDER/%"), null,
        )?.use { c ->
            while (c.moveToNext()) {
                result += Saved(
                    ContentUris.withAppendedId(collection, c.getLong(0)),
                    c.getString(1), isAudio, c.getLong(2), c.getLong(3),
                )
            }
        }
        return result
    }

    fun delete(context: Context, item: Saved) {
        context.contentResolver.delete(item.uri, null, null)
    }
}
