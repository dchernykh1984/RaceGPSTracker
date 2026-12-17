package com.dchernykh.racegpstracker.file

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.dchernykh.racegpstracker.TrackerApp
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * The ride's file in the shared Downloads through MediaStore (Android 10 and later, R5): inserted
 * without `IS_PENDING`, so a cable sees it while the ride goes on, and appended in place -- kept open
 * between its listings, since MediaProvider scans a file each time a descriptor that wrote it closes.
 * Its callers hold one lock ([RideFiles]). The price: a file deleted from the folder mid-ride takes up to
 * a minute's lines more before the listing closes it and the next line opens a new one -- Room keeps them
 * all --, and with no fix coming the last minute's lines are seen over a cable only at the next listing
 * or the end.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class DownloadsStore(
    private val context: Context,
) : TrackStore {
    private val resolver get() = context.contentResolver
    private val writing = mutableMapOf<String, ParcelFileDescriptor.AutoCloseOutputStream>()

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
        // Android 10 makes the file only at its first write: made now, so the check that it still exists finds it.
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) checkNotNull(resolver.openFileDescriptor(uri, "w")).close()
        return uri.toString()
    }

    override fun append(
        handle: String,
        bytes: ByteArray,
        sync: Boolean,
    ) {
        val out = writing[handle] ?: opened(handle).also { writing[handle] = it }
        try {
            out.write(bytes)
            if (sync) out.fd.sync()
        } catch (failed: IOException) {
            close(handle) // opened anew with the next line
            throw failed
        }
    }

    private fun opened(handle: String): ParcelFileDescriptor.AutoCloseOutputStream {
        val uri = Uri.parse(handle)
        // Android 10 keeps the row of a file deleted from the folder, and "wa" makes the file again, empty:
        // refused as the folder's is, so the next line opens a new file with its header (R5).
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) checkNotNull(resolver.openFileDescriptor(uri, "r")).close()
        return ParcelFileDescriptor.AutoCloseOutputStream(checkNotNull(resolver.openFileDescriptor(uri, "wa")))
    }

    private fun close(handle: String) {
        writing.remove(handle)?.let { runCatching { it.close() } }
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
        // Closed, MediaProvider lists the file as it is now (Android 11 and later); the scanner is asked too, for 10.
        close(handle)
        val name =
            resolver
                .query(Uri.parse(handle), arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: return
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val path = File(File(downloads, TrackerApp.FOLDER), name).absolutePath
        MediaScannerConnection.scanFile(context, arrayOf(path), arrayOf("text/plain"), null)
    }
}
