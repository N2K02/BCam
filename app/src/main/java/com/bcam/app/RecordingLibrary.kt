package com.bcam.app

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Size
import androidx.core.content.FileProvider
import java.io.File

/** One finished video that BCam recorded. */
internal data class RecordedVideo(
    val uri: Uri,
    val name: String,
    val takenAt: Long,
    val durationMs: Long,
    val sizeBytes: Long,
    /** Set only on Android 8 and 9, where videos live in the app's own folder. */
    val file: File? = null,
)

/** Reads BCam's own videos. Needs no storage permission: Android lets an app see what it created. */
internal object RecordingLibrary {
    private const val LIMIT = 30

    fun folder(context: Context): File =
        File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "BCam")

    fun recent(context: Context): List<RecordedVideo> =
        if (Build.VERSION.SDK_INT >= 29) fromMediaStore(context) else fromFolder(context)

    private fun fromMediaStore(context: Context): List<RecordedVideo> {
        if (Build.VERSION.SDK_INT < 29) return emptyList()
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val columns = arrayOf(
            MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DATE_ADDED, MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
        )
        val videos = mutableListOf<RecordedVideo>()
        context.contentResolver.query(
            collection, columns,
            "${MediaStore.Video.Media.RELATIVE_PATH} = ? AND ${MediaStore.Video.Media.IS_PENDING} = 0",
            arrayOf(Environment.DIRECTORY_MOVIES + "/BCam/"),
            "${MediaStore.Video.Media.DATE_ADDED} DESC",
        )?.use { rows ->
            while (rows.moveToNext() && videos.size < LIMIT) {
                videos += RecordedVideo(
                    uri = ContentUris.withAppendedId(collection, rows.getLong(0)),
                    name = rows.getString(1).orEmpty(),
                    takenAt = rows.getLong(2) * 1000L,
                    durationMs = rows.getLong(3),
                    sizeBytes = rows.getLong(4),
                )
            }
        }
        return videos
    }

    private fun fromFolder(context: Context): List<RecordedVideo> =
        folder(context).listFiles { f -> f.isFile && f.name.endsWith(".mp4") && f.length() > 0L }
            .orEmpty().sortedByDescending { it.lastModified() }.take(LIMIT)
            .map { file ->
                RecordedVideo(
                    uri = FileProvider.getUriForFile(context, "${context.packageName}.videos", file),
                    name = file.name, takenAt = file.lastModified(), durationMs = 0L,
                    sizeBytes = file.length(), file = file,
                )
            }

    fun thumbnail(context: Context, video: RecordedVideo): Bitmap? = runCatching {
        if (Build.VERSION.SDK_INT >= 29)
            context.contentResolver.loadThumbnail(video.uri, Size(320, 180), null)
        else null
    }.getOrNull()

    fun delete(context: Context, video: RecordedVideo): Boolean = runCatching {
        video.file?.delete() ?: (context.contentResolver.delete(video.uri, null, null) > 0)
    }.getOrDefault(false)

    fun viewIntent(video: RecordedVideo): Intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(video.uri, "video/mp4")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    fun shareIntent(video: RecordedVideo): Intent = Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, video.uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        "Share video",
    )
}

/** A provider of its own, so it never clashes with one a library brings along. */
class VideoFileProvider : FileProvider()
