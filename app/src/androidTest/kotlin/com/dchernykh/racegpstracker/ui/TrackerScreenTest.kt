package com.dchernykh.racegpstracker.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dchernykh.racegpstracker.R
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.Counts
import com.dchernykh.racegpstracker.data.HelpCall
import com.dchernykh.racegpstracker.data.PieceCode
import com.dchernykh.racegpstracker.data.Ride
import com.dchernykh.racegpstracker.data.RideState
import com.dchernykh.racegpstracker.data.Rides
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
    private var ended = 0
    private var started = 0

    private val actions =
        object : Actions {
            override fun signIn() = Unit

            override fun start(ride: Ride) {
                started++
            }

            override fun end(ride: Ride) {
                ended++
            }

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

    private fun ridden(state: String) =
        Ride(id = 3, eventId = 1, entryId = 9, key = "k", firstDay = "2026-12-20", state = state)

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
    fun theHelpButtonIsInSightUnderASeasonOfRides() {
        val rides =
            (1L..9L).map {
                ridden(
                    RideState.WAITING,
                ).copy(id = it, entryId = it, titles = "{\"en\": \"Race $it\"}")
            }
        show(Shown(rides = rides))
        rule.onNodeWithText("Race 1").assertIsDisplayed()
        rule.onNodeWithText("Race 9").assertIsNotDisplayed()
        rule.onNodeWithText(text(R.string.help)).assertIsDisplayed()
        rule.onNodeWithText("Race 9").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(text(R.string.help)).assertIsDisplayed()
    }

    @Test
    fun pastEventsAreOneLineThatOpens() {
        val over = ridden(RideState.ENDED).copy(titles = "{\"en\": \"Last week\"}", endsAt = 1_000, whole = true)
        val next =
            ridden(
                RideState.WAITING,
            ).copy(id = 4, entryId = 10, titles = "{\"en\": \"Next week\"}", endsAt = 9_000)
        val call = HelpCall(id = "c", rideId = over.id, t = 500)
        show(Shown(rides = listOf(next, over), calls = listOf(call), now = 1_001))
        rule.onNodeWithText("Next week").assertIsDisplayed()
        rule.onNodeWithText("Last week").assertDoesNotExist()
        rule.onNodeWithText(text(R.string.help_waiting)).assertIsDisplayed() // a call goes on for a day past the end
        rule.onNodeWithText(context.getString(R.string.past_events, 1)).performScrollTo().performClick()
        rule.onNodeWithText("Last week").performScrollTo().assertIsDisplayed()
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
    fun thePhoneIsNamedAsTheSiteNamesIt() {
        show(Shown(phone = "64f3"))
        rule.onNodeWithText(context.getString(R.string.version, "0.0.0", "64f3")).performScrollTo().assertIsDisplayed()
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

    @Test
    fun endAsksFirstAndTheRecordingGoesOnWithoutItsWord() {
        show(Shown(rides = listOf(ridden(RideState.RECORDING))))
        rule.onNodeWithText(text(R.string.end)).performClick() // as the second tap of a double "Start"
        rule.onNodeWithText(text(R.string.end_confirm)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.go_on)).performClick()
        rule.onNodeWithText(text(R.string.end_confirm)).assertDoesNotExist()
        assertEquals(0, ended)
        rule.onNodeWithText(text(R.string.end)).performClick()
        rule.onNode(hasText(text(R.string.end)) and hasAnyAncestor(isDialog())).performClick()
        assertEquals(1, ended)
        rule.onNodeWithText(text(R.string.end_confirm)).assertDoesNotExist()
    }

    @Test
    fun startAsksOnADayThatIsNotTheEvents() {
        val day = 86_400_000L
        val now = System.currentTimeMillis()
        val coming = ridden(RideState.WAITING).copy(firstDay = Rides.day(now + 9 * day), endsAt = now + 10 * day)
        val state = mutableStateOf(Shown(rides = listOf(coming), now = now))
        rule.setContent { MaterialTheme { TrackerScreen(state.value, "en", "0.0.0", actions) } }
        val question = context.getString(R.string.start_other_day, dayInWords(coming.firstDay, "en"))
        rule.onNodeWithText(text(R.string.start)).performClick()
        rule.onNodeWithText(question).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.cancel)).performClick()
        assertEquals(0, started)
        rule.onNodeWithText(text(R.string.start)).performClick()
        rule.onNode(hasText(text(R.string.start)) and hasAnyAncestor(isDialog())).performClick()
        assertEquals(1, started)
        state.value = state.value.copy(rides = listOf(coming.copy(firstDay = Rides.day(now))))
        rule.onNodeWithText(text(R.string.start)).performClick() // its own day: at once
        assertEquals(2, started)
    }

    @Test
    fun aTrackTheSiteKeepsForLaterSaysWhyAndIsNotCalledWhole() {
        val ride = ridden(RideState.ENDED).copy(whole = true)
        show(Shown(rides = listOf(ride), counts = mapOf(ride.id to Counts(93, 0, null, PieceCode.OUTSIDE_DAYS))))
        rule.onNodeWithText(text(R.string.later_outside_days)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.whole)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.whole_rest)).assertDoesNotExist()
    }

    @Test
    fun aRaceAfterATryAtHomeIsSaidToBeOnTheSite() {
        val ride = ridden(RideState.ENDED).copy(whole = true)
        show(Shown(rides = listOf(ride), counts = mapOf(ride.id to Counts(647, 615, null, PieceCode.OUTSIDE_DAYS))))
        rule.onNodeWithText(text(R.string.later_outside_days)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.whole_rest)).assertIsDisplayed()
    }
}
