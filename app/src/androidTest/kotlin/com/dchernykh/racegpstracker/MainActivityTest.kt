package com.dchernykh.racegpstracker

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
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
        rule.onNodeWithText(rule.activity.getString(R.string.version, BuildConfig.VERSION_NAME)).assertIsDisplayed()
    }

    @Test
    fun theScreenKeepsClearOfTheStatusBar() {
        rule.onRoot().assertIsDisplayed()
        val title = rule.onNodeWithText(rule.activity.getString(R.string.app_name)).fetchSemanticsNode()
        val insets = ViewCompat.getRootWindowInsets(rule.activity.window.decorView)
        val bar = insets?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0
        assertTrue("the title at ${title.boundsInWindow.top} under a bar of $bar", title.boundsInWindow.top >= bar)
    }
}
