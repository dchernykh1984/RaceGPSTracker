package com.dchernykh.racegpstracker

import android.content.res.Configuration
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MainActivityTurnTest {
    @Test
    fun aTurnOfTheScreenKeepsTheActivityAndWhatItWasInTheMiddleOf() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val before = controller.get()
        val turned =
            Configuration(before.resources.configuration).apply {
                orientation = Configuration.ORIENTATION_LANDSCAPE
                screenWidthDp = before.resources.configuration.screenHeightDp
                screenHeightDp = before.resources.configuration.screenWidthDp
            }
        controller.configurationChange(turned)
        assertSame(before, controller.get())
        controller.pause().stop().destroy()
    }
}
