package com.dchernykh.racegpstracker

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class TrackerAppTest {
    private val default = Locale.getDefault()
    private val app get() = TrackerApp.of(ApplicationProvider.getApplicationContext<Context>())

    @After
    fun restore() = Locale.setDefault(default)

    @Test
    @Config(qualifiers = "ru")
    fun theSitesWordsFollowTheLanguageTheScreenTookNotTheListsFirst() {
        Locale.setDefault(Locale.GERMAN) // the phone's first language, which the app has no words for
        assertEquals("ru", app.language())
    }

    @Test
    @Config(qualifiers = "kk")
    fun aKazakhScreenAsksTheSiteInKazakh() = assertEquals("kk", app.language())

    @Test
    fun thePhonesNameIsTheSitesFirstFourLetters() =
        assertEquals(app.settings.installation.substring(0, 4), app.settings.letters)

    @Test
    fun theTracksAnswerAfterAFailureSendsACallAtOnceToo() {
        app.sender.linkHeard()
        assertTrue(app.help.back.get())
    }

    @Test
    fun theTracksSenderKnowsThatACallFoundNoLink() {
        assertFalse(app.sender.callFailing())
        app.help.failing = true
        assertTrue(app.sender.callFailing())
    }

    @Test
    @Config(qualifiers = "fr")
    fun aLanguageTheAppHasNoWordsForIsEnglish() = assertEquals("en", app.language())
}
