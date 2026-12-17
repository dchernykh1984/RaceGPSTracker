package com.dchernykh.racegpstracker.file

import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.dchernykh.racegpstracker.TrackerApp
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
        assertThrows(FileNotFoundException::class.java) {
            store.append(handle, "1797236340000#43238100#76945000#6#83#71#0#\n".toByteArray(), sync = true)
        }
        context.contentResolver.delete(Uri.parse(handle), null, null)
    }
}
