package com.dchernykh.racegpstracker.file

import com.dchernykh.racegpstracker.data.Position
import com.dchernykh.racegpstracker.data.Ride
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.record.Positions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Where the ride's files live, and how one is appended (R5): Downloads, or a folder in the tests. */
interface TrackStore {
    /** A new file of [name]; its handle -- a content address or a path -- kept with the ride. */
    fun create(name: String): String

    /** [bytes] at the end of the file; flushed to the storage when [sync]. */
    fun append(
        handle: String,
        bytes: ByteArray,
        sync: Boolean,
    )

    /** False when a stop cut the last line: it is ended before the file goes on. */
    fun endsWithLineBreak(handle: String): Boolean

    /** The system asked to list the file, so a cable sees it up to now (R5). */
    fun scan(handle: String)
}

/** A plain folder: the public Downloads before Android 10 (with the storage permission), a test's own. */
class FolderStore(
    private val folder: File,
    private val scanner: (String) -> Unit = {},
) : TrackStore {
    override fun create(name: String): String {
        folder.mkdirs()
        var file = File(folder, name)
        var n = 1
        while (file.exists()) { // never over another ride's file
            file = File(folder, name.replace(".track.txt", "-${n++}.track.txt"))
        }
        file.createNewFile()
        return file.absolutePath
    }

    override fun append(
        handle: String,
        bytes: ByteArray,
        sync: Boolean,
    ) {
        // A file deleted meanwhile is not made again without its header, as MediaStore's is not (Android 10's
        // checked by its store).
        if (!File(handle).exists()) throw FileNotFoundException(handle)
        FileOutputStream(handle, true).use { out ->
            out.write(bytes)
            if (sync) out.fd.sync()
        }
    }

    override fun endsWithLineBreak(handle: String): Boolean =
        RandomAccessFile(handle, "r").use { file ->
            file.length() == 0L ||
                file.run {
                    seek(length() - 1)
                    read()
                } == '\n'.code
        }

    override fun scan(handle: String) = scanner(handle)
}

/**
 * The ride's file in the format of contracts/ride-file.md: a line a position, appended after it is
 * in Room, synced every ten positions, at a break and at the end; the system asked to list it every
 * minute and at the end. Room is the record: a file that cannot be written never stops the ride.
 */
class RideFiles(
    private val store: TrackStore,
    private val db: TrackerDatabase,
    private val source: () -> String,
) {
    private class Opened(
        val handle: String,
    ) {
        var unsynced = 0
        var scannedAt = -SCAN_EVERY_MS // the first line listed at once; MIN_VALUE would overflow the difference
    }

    private val opened = mutableMapOf<Long, Opened>()
    private val lock = Mutex()

    /** The line [position] is appended to [ride]'s file; false when the file cannot be written. */
    suspend fun append(
        ride: Ride,
        position: Position,
        elapsedMs: Long,
    ): Boolean =
        lock.withLock {
            // Off the main thread the service's loop runs on: a file is opened and written each second.
            withContext(Dispatchers.IO) {
                // A write that failed part-way: opened again, its cut line is ended before the next.
                runCatching { write(ride, position, elapsedMs) }.onFailure { opened.remove(ride.id) }.isSuccess
            }
        }

    private suspend fun write(
        ride: Ride,
        position: Position,
        elapsedMs: Long,
    ) {
        val file = opened[ride.id] ?: open(ride).also { opened[ride.id] = it }
        file.unsynced++
        val sync = file.unsynced >= SYNC_EVERY || position.flags and Positions.AFTER_BREAK != 0
        store.append(file.handle, line(position).toByteArray(), sync)
        if (sync) file.unsynced = 0
        if (elapsedMs - file.scannedAt >= SCAN_EVERY_MS) {
            store.scan(file.handle)
            file.scannedAt = elapsedMs
        }
    }

    /** At the end: what is written synced and listed. */
    suspend fun end(ride: Ride) {
        lock.withLock {
            val file = opened.remove(ride.id) ?: return
            withContext(Dispatchers.IO) {
                runCatching {
                    store.append(file.handle, ByteArray(0), sync = true)
                    store.scan(file.handle)
                }
            }
        }
    }

    private suspend fun open(ride: Ride): Opened {
        val kept = ride.fileUri
        // A kept file that no longer opens -- deleted, its permission gone -- gives way to a new one for the rest.
        val whole = kept?.let { runCatching { store.endsWithLineBreak(it) }.getOrNull() }
        if (kept != null && whole != null) {
            if (!whole) store.append(kept, "\n".toByteArray(), sync = true)
            return Opened(kept)
        }
        val handle = store.create(name(ride))
        store.append(handle, header(ride).toByteArray(), sync = true)
        // Kept so a restart appends to this one, never to a "(1)" copy.
        db.rides().keepFile(ride.id, handle)
        return Opened(handle)
    }

    private fun header(ride: Ride): String =
        "# ride-track v1 event=${ride.eventId} entry=${ride.entryId} source=${source()}\n"

    companion object {
        const val SYNC_EVERY = 10
        const val SCAN_EVERY_MS = 60_000L

        /** `<event>-<entry>-<date>.track.txt`, the date the event's first day, else the start's. */
        fun name(ride: Ride): String {
            val date =
                ride.firstDay.ifEmpty {
                    SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
                        .apply { timeZone = TimeZone.getTimeZone("UTC") }
                        .format(Date(ride.startedAt ?: 0L))
                }
            return "${ride.eventId}-${ride.entryId}-$date.track.txt"
        }

        /** `t#lat#lon#acc#speed#battery#flags#`, a line a position. */
        fun line(position: Position): String = with(position) { "$t#$lat#$lon#$acc#$speed#$battery#$flags#\n" }
    }
}
