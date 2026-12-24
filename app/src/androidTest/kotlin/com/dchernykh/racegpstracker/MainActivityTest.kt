package com.dchernykh.racegpstracker

import android.graphics.Color
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Test
    fun theScreenNamesTheAppAndItsVersion() {
        rule.onNodeWithText(rule.activity.getString(R.string.app_name)).assertIsDisplayed()
        val letters = TrackerApp.of(rule.activity).settings.letters
        val version = rule.activity.getString(R.string.version, BuildConfig.VERSION_NAME, letters)
        rule.onNodeWithText(version).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun theScreenKeepsClearOfTheStatusBar() {
        rule.onRoot().assertIsDisplayed()
        val title = rule.onNodeWithText(rule.activity.getString(R.string.app_name)).fetchSemanticsNode()
        val insets = ViewCompat.getRootWindowInsets(rule.activity.window.decorView)
        val bar = insets?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0
        assertTrue("the title at ${title.boundsInWindow.top} under a bar of $bar", title.boundsInWindow.top >= bar)
    }

    @Test
    fun thePhonesClockIsDarkOnTheScreensLightGround() {
        val window = rule.activity.window
        assertTrue(WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars)
    }

    @Test
    @Suppress("DEPRECATION") // read on Android 7 alone, where the bar has its colour from the window
    fun backAndHomeWhiteOnAndroid7KeepADarkGround() {
        assumeTrue(Build.VERSION.SDK_INT < Build.VERSION_CODES.O)
        val bar = rule.activity.window.navigationBarColor
        assertTrue(Color.alpha(bar) >= 0x80 && Color.luminance(bar) < 0.1f)
    }
}
