package com.dchernykh.racegpstracker.file

import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.dchernykh.racegpstracker.TrackerApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import java.io.FileNotFoundException

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.Q)
class DownloadsStoreTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun aFileDeletedFromTheFolderMidRideIsNotMadeAgainWithoutItsHeader() {
        val store = DownloadsStore(context)
        val name = "deleted-${System.nanoTime()}.track.txt"
        val handle = store.create(name)
        store.append(handle, "# ride-track v1\n".toByteArray(), sync = true)
        // Another app deletes the file from the folder, as a file manager does.
        val rm = instrumentation.uiAutomation.executeShellCommand("rm /sdcard/Download/${TrackerApp.FOLDER}/$name")
        ParcelFileDescriptor.AutoCloseInputStream(rm).use { it.readBytes() }
        store.scan(handle) // the minute's listing lets the open file go
        assertThrows(FileNotFoundException::class.java) {
            store.append(handle, "1797236340000#43238100#76945000#6#83#71#0#\n".toByteArray(), sync = true)
        }
        context.contentResolver.delete(Uri.parse(handle), null, null)
    }

    private fun listedSize(handle: String): Long =
        context.contentResolver
            .query(Uri.parse(handle), arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)!!
            .use { if (it.moveToFirst()) it.getLong(0) else -1 }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.R)
    fun theLinesAreListedAtTheMinutesListingNotAtEachLine() {
        val store = DownloadsStore(context)
        val handle = store.create("listed-${System.nanoTime()}.track.txt")
        repeat(3) { store.append(handle, "line $it\n".toByteArray(), sync = false) }
        Thread.sleep(1_500)
        assertEquals(0L, listedSize(handle)) // MediaProvider not woken by each line
        store.scan(handle)
        val listed = (1..50).map { listedSize(handle).also { Thread.sleep(100) } }.last()
        assertEquals(21L, listed)
        context.contentResolver.delete(Uri.parse(handle), null, null)
    }
}
