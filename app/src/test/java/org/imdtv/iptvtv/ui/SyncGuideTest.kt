package org.imdtv.iptvtv.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.imdtv.iptvtv.IptvApp
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.sync.SyncManager
import org.imdtv.iptvtv.data.sync.SyncRole
import org.imdtv.iptvtv.ui.settings.SyncGuideCard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Two boxes paired by following the steps, over a real connection. */
@RunWith(RobolectricTestRunner::class)
@Config(application = IptvApp::class, sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class SyncGuideTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()
    private val app get() = ApplicationProvider.getApplicationContext<IptvApp>()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private fun box() = SyncManager(app, PreferenceDataStoreFactory.create(scope = scope) { java.io.File(tmp.newFolder(), "s.preferences_pb") }, app.container.backup, {}, scope,
        lan = { java.net.InetAddress.getLoopbackAddress() })
    private val here by lazy { box() }; private val there by lazy { box() }
    private var closed by mutableStateOf(false)

    @After fun stop() { runBlocking { here.setRole(SyncRole.OFF); there.setRole(SyncRole.OFF) }; scope.cancel() }

    private fun str(id: Int, vararg a: Any) = app.getString(id, *a)
    private fun wait(what: String, done: () -> Boolean) = try { rule.waitUntil(15_000) { ShadowLooper.idleMainLooper(); done() } } catch (e: androidx.compose.ui.test.ComposeTimeoutException) { throw AssertionError("never: $what") }
    private fun see(text: String) = wait(text) { rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    private fun click(text: String) { see(text); rule.onAllNodes(hasClickAction() and (hasText(text) or androidx.compose.ui.test.hasAnyDescendant(hasText(text)))).onLast().performClick(); rule.waitForIdle() }

    @Test fun thisIsTheMainBox() {
        here.start(); rule.setContent { if (!closed) SyncGuideCard(here) { closed = true } }
        click(str(R.string.sg_from)); see(str(R.string.sg_other)); click(str(R.string.tour_next)); see(str(R.string.sg_wait))
        wait("serving") { here.served != null }
        runBlocking {
            there.setRole(SyncRole.FOLLOWER); assertTrue(there.hello(here.served!!))
            assertTrue(there.pair(here.served!!, here.pairing.value!!.code, pullNow = false))
        }
        see(str(R.string.sg_done)); see(str(R.string.sg_done_from, here.state.value.followers.single().name)); click(str(R.string.set_b_ok)); wait("closed") { closed }
    }

    @Test fun thisBoxCopiesTheMainOne() {
        runBlocking { there.setRole(SyncRole.MASTER) }; there.start(); wait("serving") { there.served != null }
        rule.setContent { if (!closed) SyncGuideCard(here, { flowOf(listOf(there.served!!)) }) { closed = true } }
        click(str(R.string.sg_to)); see(str(R.string.sg_replace)); click(str(R.string.tour_next)); click(there.served!!.name)
        see(str(R.string.sg_code)); wait("code") { there.pairing.value != null }
        val right = there.pairing.value!!.code; val wrong = if (right == "111111") "222222" else "111111"
        rule.onNode(hasSetTextAction()).performTextInput(wrong); click(str(R.string.set_b_pair)); see(str(R.string.set_b_wrong_code))
        there.pairing.value = null; click(there.served!!.name); see(str(R.string.sg_code)); wait("a new code") { there.pairing.value != null }
        rule.onNode(hasSetTextAction()).performTextInput(there.pairing.value!!.code); click(str(R.string.set_b_pair))
        see(str(R.string.sg_done)); see(str(R.string.sg_done_to, there.served!!.name)); wait("saved") { here.state.value.master != null }
        assertEquals(SyncRole.FOLLOWER, here.state.value.role)
    }

    @Test fun nothingFoundSaysWhatToCheck() {
        rule.setContent { SyncGuideCard(here, { flowOf(emptyList()) }) { } }
        click(str(R.string.sg_to)); click(str(R.string.tour_next)); see(str(R.string.sg_pick))
        rule.mainClock.advanceTimeBy(9_000); see(str(R.string.sg_none)); click(str(R.string.sg_back)); see(str(R.string.sg_first))
    }
}
