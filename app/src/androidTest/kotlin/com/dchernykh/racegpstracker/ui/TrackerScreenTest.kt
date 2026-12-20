package com.dchernykh.racegpstracker.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dchernykh.racegpstracker.R
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.Ride
import com.dchernykh.racegpstracker.signin.Entry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TrackerScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var helped = 0
    private var taken: Entry? = null
    private var signedOut = 0

    private val actions =
        object : Actions {
            override fun signIn() = Unit

            override fun start(ride: Ride) = Unit

            override fun end(ride: Ride) = Unit

            override fun share(ride: Ride) = Unit

            override fun agree(
                ride: Ride,
                yes: Boolean,
            ) = Unit

            override fun help() {
                helped++
            }

            override fun callOff(id: String) = Unit

            override fun fix(warning: Warning) = Unit

            override fun take(entry: Entry) {
                taken = entry
            }

            override fun signOut() {
                signedOut++
            }
        }

    private fun show(shown: Shown = Shown()) =
        rule.setContent {
            MaterialTheme { TrackerScreen(shown, "en", "0.0.0", actions) }
        }

    private fun text(id: Int) = context.getString(id)

    @Test
    fun helpHeldTwoSecondsAsksToConfirmAndSendsOnlyThen() {
        show()
        rule.mainClock.autoAdvance = false
        val help = rule.onNodeWithText(text(R.string.help))
        help.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(2_100)
        help.performTouchInput { up() }
        rule.mainClock.autoAdvance = true
        rule.onNodeWithText(text(R.string.help_confirm)).assertIsDisplayed()
        assertEquals(0, helped)
        rule.onNodeWithText(text(R.string.help_send)).performClick()
        assertEquals(1, helped)
    }

    @Test
    fun aShortTapCallsNoOne() {
        show()
        rule.onNodeWithText(text(R.string.help)).performClick()
        rule.onNodeWithText(text(R.string.help_confirm)).assertDoesNotExist()
        assertEquals(0, helped)
    }

    @Test
    fun theNoteThatACallReachesNoOneNamesTheEmergencyNumber() {
        rule.setContent {
            MaterialTheme { TrackerScreen(Shown(note = R.string.help_no_one), "en", "0.0.0", actions) }
        }
        rule.onNodeWithText(context.getString(R.string.help_no_one, Words.EMERGENCY)).assertIsDisplayed()
    }

    @Test
    fun aScreenReadersTapOpensTheConfirmationAtOnce() {
        show()
        rule
            .onNode(hasClickAction() and hasText(text(R.string.help)) and hasText(text(R.string.help_hold)))
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithText(text(R.string.help_confirm)).assertIsDisplayed()
    }

    @Test
    fun theEntriesToChooseAreEachATapThatTakesIt() {
        val entry = Entry(9, 1, """{"en": "Brevet"}""", "2026-12-20", "Ivan", "7")
        show(Shown(account = "Ivan", choices = listOf(entry)))
        rule.onNodeWithText(text(R.string.choose_event)).assertIsDisplayed()
        rule.onNodeWithText("Brevet").performClick()
        assertEquals(entry, taken)
    }

    @Test
    fun signedInTheScreenNamesTheAccountAndSignsOut() {
        show(Shown(account = "Ivan"))
        rule.onNodeWithText(context.getString(R.string.signed_in_as, "Ivan")).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.sign_in)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.sign_out)).performClick()
        assertEquals(1, signedOut)
    }

    @Test
    fun signedOutTheScreenOffersSignIn() {
        show()
        rule.onNodeWithText(text(R.string.sign_in)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.sign_out)).assertDoesNotExist()
    }

    @Test
    fun signedInTheScreenSaysNoEntriesOnlyOnceTheSiteSaidSo() {
        val state = mutableStateOf(Shown(account = "Ivan"))
        rule.setContent { MaterialTheme { TrackerScreen(state.value, "en", "0.0.0", actions) } }
        rule.onNodeWithText(text(R.string.no_entries)).assertDoesNotExist() // asked, no answer yet: nothing said
        rule.onNodeWithText(text(R.string.site_no_answer)).assertDoesNotExist()
        state.value = state.value.copy(entries = Answer.NONE)
        rule.onNodeWithText(text(R.string.site_no_answer)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.no_entries)).assertDoesNotExist() // offline is not "no entries"
        state.value = state.value.copy(entries = Answer.GOT)
        rule.onNodeWithText(text(R.string.no_entries)).assertIsDisplayed()
    }

    @Test
    fun anEntryAlreadyOnThePhoneIsOfferedNoMore() {
        val entry = Entry(9, 1, """{"en": "Brevet"}""", "2026-12-20", "Ivan", "7")
        val ride = Ride(eventId = 1, entryId = 9, key = "k", titles = """{"en": "Brevet"}""", firstDay = "2026-12-20")
        show(Shown(account = "Ivan", rides = listOf(ride), choices = listOf(entry)))
        rule.onNodeWithText(text(R.string.choose_event)).assertDoesNotExist()
    }

    @Test
    fun anEntryWhoseKeyIsGoneIsOfferedAgain() {
        val entry = Entry(9, 1, """{"en": "Brevet"}""", "2026-12-20", "Ivan", "7")
        val ride =
            Ride(eventId = 1, entryId = 9, key = "k", titles = """{"en": "Brevet"}""", firstDay = "2026-12-20")
                .copy(blocked = Blocked.KEY_GONE)
        show(Shown(account = "Ivan", rides = listOf(ride), choices = listOf(entry)))
        rule.onNodeWithText(text(R.string.choose_event)).assertIsDisplayed()
    }
}
