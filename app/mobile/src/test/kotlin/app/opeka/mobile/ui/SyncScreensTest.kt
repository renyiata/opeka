package app.opeka.mobile.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.opeka.mobile.data.UnfinishedRide
import app.opeka.mobile.sync.ChosenServer
import app.opeka.mobile.sync.RideOnlySwitch.Check
import app.opeka.mobile.sync.RideOnlySwitch.Obstacle
import app.opeka.mobile.sync.SyncProblem
import app.opeka.mobile.sync.TestRoot
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class SyncScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private var ui by mutableStateOf(TestRides.home)
    private val log = LogUi(LocalDate.parse("2027-01-05"), loaded = true)
    private var sync by mutableStateOf(SyncUi())
    private val done = mutableListOf<String>()

    private val connected = SyncUi(address = "https://opeka.test", lastSyncAt = Instant.parse("2027-01-05T12:00:00Z"))
    private val conflict = ConflictUi("conflict-1", "Endurance 45 min", "Jan 2, 2027", "RPE", "5", "7", "revision-1")

    private fun show(state: SyncUi) {
        sync = state
        val actions = SyncActions(
            connect = { address -> done += "connect $address" },
            trust = { same -> done += "trust $same" },
            keepServer = { done += "keep" },
            login = { password -> done += password },
            syncNow = { done += "sync" },
            uploadEarlier = { done += "upload $it" },
            settle = { conflict, keepOther -> done += "${conflict.id} $keepOther" },
            moveTraining = { done += "move" },
            useOther = { done += "use" },
            disconnect = { done += "disconnect" },
        )
        compose.setContent { OpekaApp(ui, RideActions(), log, LogActions(), HistoryActions(), sync, actions) }
    }

    private fun openSettings() = compose.onNodeWithContentDescription("Settings").performClick()

    @Test
    fun `logging in passes on only the password`() {
        show(SyncUi(chosen = ChosenServer("https://opeka.test")))
        openSettings()
        compose.onNodeWithText("Not connected", substring = true).assertExists()
        compose.onNodeWithText("Log in").performScrollTo().assertIsNotEnabled()
        compose.onNode(hasSetTextAction() and hasText("Password")).performScrollTo().performTextInput("test")
        compose.onNodeWithText("Log in").performScrollTo().performClick()
        assertEquals(listOf("test"), done)
        compose.onNodeWithText("Log in").assertIsNotEnabled()
    }

    // SYS-22
    @Test
    fun `I enter the address, confirm its certificate, then log in`() {
        show(SyncUi())
        openSettings()
        compose.onNodeWithText("Log in").assertDoesNotExist()
        compose.onNode(hasSetTextAction() and hasText("Server address")).performScrollTo().performTextInput("opeka.test")
        compose.onNodeWithText("Next").performScrollTo().performClick()
        val server = ChosenServer("https://opeka.test", "test")
        sync = SyncUi(question = CertificateQuestion(server, List(32) { "AB" }.joinToString(":")))
        compose.onNodeWithText("Log in").assertDoesNotExist()
        compose.onNodeWithText(List(4) { List(8) { "AB" }.joinToString(":") }.joinToString("\n")).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Cancel").performScrollTo().performClick()
        compose.onNodeWithText("It is the same").performScrollTo().performClick()
        assertEquals(listOf("connect opeka.test", "keep", "trust true"), done)
        sync = SyncUi(chosen = server)
        compose.onNodeWithText("Log in").performScrollTo().assertIsNotEnabled()
    }

    // SYS-22
    @Test
    fun `another server is only used after a new login`() {
        show(connected)
        openSettings()
        compose.onNodeWithText("Log in").assertDoesNotExist()
        compose.onNodeWithText("Change server").performScrollTo().performClick()
        compose.onNodeWithText("asks what to do before it sends anything", substring = true).assertExists()
        compose.onNodeWithText("Sync now").assertDoesNotExist()
        sync = connected.copy(chosen = ChosenServer("https://other.test"))
        compose.onNodeWithText("Log in").performScrollTo().assertIsNotEnabled()
        sync = connected.copy(address = "https://other.test")
        compose.onNodeWithText("Sync now").performScrollTo().assertIsDisplayed()
    }

    // SYS-22
    @Test
    fun `another server is explained before anything is sent`() {
        val question = OtherServerQuestion("https://other.test", records = 40, shared = 0, maybeSomeoneElses = true, canReplace = true)
        show(connected.copy(chosen = ChosenServer("https://other.test"), other = question))
        openSettings()
        compose.onNodeWithText("Nothing was sent to it yet.", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("It may belong to someone else.", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Move my training there").performScrollTo().performClick()
        compose.onNodeWithText("Use what is on that server").performScrollTo().performClick()
        compose.onNodeWithText("Cancel").performScrollTo().performClick()
        assertEquals(listOf("move", "use", "keep"), done)

        sync = connected.copy(other = question.copy(shared = 39, maybeSomeoneElses = false))
        compose.onNodeWithText("someone else", substring = true).assertDoesNotExist()
        compose.onNodeWithText("39 of its 40 entries", substring = true).performScrollTo().assertIsDisplayed()
        sync = SyncUi(other = question.copy(canReplace = false))
        compose.onNodeWithText("Use what is on that server").assertDoesNotExist()
        compose.onNodeWithText("erase the device", substring = true).performScrollTo().assertIsDisplayed()
    }

    // SYS-24
    @Test
    fun `disconnecting says first what happens to the plan`() {
        show(connected.copy(unsynced = 3))
        openSettings()
        compose.onNodeWithText("Disconnect").performScrollTo().performClick()
        compose.onNodeWithText("makes a new plan on this device", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Not synced yet: 3. They stay", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Stay connected").performScrollTo().performClick()
        assertEquals(emptyList<String>(), done)
        compose.onNodeWithText("Disconnect").performScrollTo().performClick()
        compose.onNodeWithText("Disconnect from the server").performScrollTo().performClick()
        assertEquals(listOf("disconnect"), done)
        sync = SyncUi()
        compose.onNodeWithText("Disconnect").assertDoesNotExist()
    }

    // SYS-24
    @Test
    fun `erasing without a safe check needs a second confirmation`() {
        var device by mutableStateOf(DeviceUi())
        val actions = DeviceActions(checkErase = { done += "check" }, erase = { done += "erase $it" })
        var hasServer by mutableStateOf(true)
        compose.setContent { EraseScreen(device, actions, hasServer) {} }
        compose.onNodeWithText("Erase without a check").assertDoesNotExist()
        compose.onNodeWithText("Check this device").performScrollTo().performClick()
        device = DeviceUi(eraseCheck = Check.Blocked(Obstacle.DECLINED, 2))
        compose.onNodeWithText("2 rides are only on this device", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Erase without a check").performScrollTo().performClick()
        compose.onNodeWithText("lost for good", substring = true).performScrollTo().assertIsDisplayed()
        assertEquals(listOf("check"), done)
        compose.onNodeWithText("Lose them and erase this device").performScrollTo().performClick()
        device = DeviceUi(eraseCheck = Check.Safe(1, 2))
        compose.onNodeWithText("Lose them and erase this device").assertDoesNotExist()
        compose.onNodeWithText("Erase this device now").performScrollTo().performClick()
        assertEquals(listOf("check", "erase false", "erase true"), done)

        device = DeviceUi()
        hasServer = false
        compose.onNodeWithText("Check this device").assertDoesNotExist()
        compose.onNodeWithText("Lose them and erase this device", substring = true).assertDoesNotExist()
    }

    // SYS-22
    @Test
    fun `settings show the fingerprint of the saved certificate`() {
        show(connected.copy(certificate = TestRoot.ENCODED))
        openSettings()
        compose.onNodeWithText(TestRoot.FINGERPRINT.split(":").chunked(8).joinToString("\n") { it.joinToString(":") }).performScrollTo().assertIsDisplayed()
        sync = connected
        compose.onNodeWithText("SHA-256 fingerprint", substring = true).assertDoesNotExist()
    }

    // SYS-10
    @Test
    fun `settings show the last sync, what is waiting and why`() {
        show(connected.copy(unsynced = 2, problem = SyncProblem.OFFLINE))
        openSettings()
        compose.onNodeWithText("Last sync: ", substring = true).assertExists()
        compose.onNodeWithText("Not synced yet: 2").assertExists()
        compose.onNodeWithText("can't be reached", substring = true).assertExists()
        compose.onNodeWithText("Sync now").performScrollTo().performClick()
        assertEquals(listOf("sync"), done)
    }

    @Test
    fun `earlier rides are asked about once, after an interrupted ride is dealt with`() {
        ui = TestRides.home.copy(unfinished = UnfinishedRide("ride-1", "Endurance 45 min", Instant.EPOCH))
        show(connected.copy(earlierRides = 3))
        compose.onNodeWithText("Resume").assertIsDisplayed()
        ui = TestRides.home
        compose.onNodeWithText("This device has 3 rides", substring = true).assertIsDisplayed()
        compose.onNodeWithText("This choice is final", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Keep only on this device").performClick()
        assertEquals(listOf("upload false"), done)
        sync = connected
        compose.onNodeWithText("Today is a rest day.").performScrollTo().assertIsDisplayed()
    }

    // SYS-6
    @Test
    fun `a conflict shows both answers and I choose`() {
        show(connected.copy(conflicts = listOf(conflict)))
        compose.onNodeWithText("Choose what to keep").performScrollTo().performClick()
        compose.onNodeWithText("RPE now: 5").assertIsDisplayed()
        compose.onNodeWithText("The other answer: 7").assertIsDisplayed()
        compose.onNodeWithText("Use the other").performClick()
        compose.onNodeWithText("Keep it").performClick()
        assertEquals(listOf("conflict-1 true", "conflict-1 false"), done)
        sync = connected
        compose.onNodeWithText("There is nothing left to choose.").assertIsDisplayed()
    }

    @Test
    fun `a login that stopped working is shown on the first screen`() {
        show(connected.copy(problem = SyncProblem.LOGIN))
        compose.onNodeWithText("Log in to the server again in Settings", substring = true).assertExists()
        openSettings()
        compose.onNodeWithText("Log in").assertExists()
    }
}
