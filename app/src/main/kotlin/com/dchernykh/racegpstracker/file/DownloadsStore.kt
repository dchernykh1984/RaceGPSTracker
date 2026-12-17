package com.dchernykh.racegpstracker.file

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.dchernykh.racegpstracker.TrackerApp
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * The ride's file in the shared Downloads through MediaStore (Android 10 and later, R5): inserted
 * without `IS_PENDING`, so a cable sees it while the ride goes on, and appended in place.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class DownloadsStore(
    private val context: Context,
) : TrackStore {
    private val resolver get() = context.contentResolver

    override fun create(name: String): String {
        val values =
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/${TrackerApp.FOLDER}")
            }
        val uri =
            checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)) {
                "Downloads refused the ride's file"
            }
        return uri.toString()
    }

    override fun append(
        handle: String,
        bytes: ByteArray,
        sync: Boolean,
    ) {
        val uri = Uri.parse(handle)
        // Android 10 keeps the row of a file deleted from the folder, and "wa" makes the file again, empty:
        // refused as the folder's is, so the next line opens a new file with its header (R5).
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) checkNotNull(resolver.openFileDescriptor(uri, "r")).close()
        checkNotNull(resolver.openFileDescriptor(uri, "wa")).use { descriptor ->
            FileOutputStream(descriptor.fileDescriptor).use { out ->
                out.write(bytes)
                if (sync) out.fd.sync()
            }
        }
    }

    override fun endsWithLineBreak(handle: String): Boolean =
        checkNotNull(resolver.openFileDescriptor(Uri.parse(handle), "r")).use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).use { input ->
                val channel = input.channel
                val size = channel.size()
                if (size == 0L) return@use true
                channel.position(size - 1)
                input.read() == '\n'.code
            }
        }

    override fun scan(handle: String) {
        val name =
            resolver
                .query(Uri.parse(handle), arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: return
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val path = File(File(downloads, TrackerApp.FOLDER), name).absolutePath
        MediaScannerConnection.scanFile(context, arrayOf(path), arrayOf("text/plain"), null)
    }
}
