package org.imdtv.iptvtv.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import java.io.File
import okhttp3.OkHttpClient
import org.imdtv.iptvtv.data.vpn.Vpns
import org.imdtv.iptvtv.data.vpn.VpnsTest
import org.imdtv.iptvtv.ui.settings.VpnScreen
import org.imdtv.iptvtv.ui.settings.VpnRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-xhdpi")
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class VpnPageTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val vpns = Vpns(ApplicationProvider.getApplicationContext<Context>(), OkHttpClient(), File("/none"))
    private var picked by mutableStateOf("")
    private var closed = false

    private fun show(phone: Boolean) = rule.setContent { VpnScreen(vpns, picked, phone, { picked = it }) { closed = true } }.also { rule.waitForIdle() }
    private fun press(k: Key, times: Int = 1) = repeat(times) { rule.onNode(isFocused()).performKeyInput { pressKey(k) }; rule.waitForIdle() }
    private fun focusedOn(text: String) = rule.onNode(isFocused()).assert(hasText(text, substring = true))
    /** A copy in build/ for a look. */
    private fun picture(name: String) = File("build/$name.png").outputStream().use { v().compress(Bitmap.CompressFormat.PNG, 100, it) }
    private fun v() = rule.activity.window.decorView.let { d -> Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888).also { d.draw(android.graphics.Canvas(it)) } }

    @Test fun theRemoteChoosesTestsAndDeletes() {
        val v = vpns.add(VpnsTest.SAMPLE, "Home"); picked = v.id
        lateinit var mode: InputModeManager; var open by mutableStateOf(false)
        rule.setContent { mode = LocalInputModeManager.current; if (open) VpnScreen(vpns, picked, false, { picked = it }) { closed = true } }
        rule.runOnIdle { mode.requestInputMode(InputMode.Keyboard); open = true }; rule.waitForIdle()
        focusedOn("Home"); picture("vpn-tv")
        press(Key.DirectionUp); focusedOn("Off"); press(Key.DirectionCenter); assertEquals("", picked)
        press(Key.DirectionDown); press(Key.DirectionCenter); assertEquals("chosen, and tried at once", v.id, picked)
        rule.waitUntil(5000) { rule.onAllNodes(hasText("VPNs don't work on this kind of device.")).fetchSemanticsNodes().isNotEmpty() }
        press(Key.DirectionDown, 3); focusedOn("Delete this VPN")
        press(Key.DirectionCenter); focusedOn("Press again"); assertEquals(v.id, picked)
        press(Key.DirectionCenter); assertEquals("", picked)
        rule.waitUntil(5000) { vpns.list.value.isEmpty() }
    }

    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi") fun anOpenVpnFileAsksForItsLogin() {
        show(phone = true)
        rule.onNodeWithText("Paste the file's text").performScrollTo().performClick()
        rule.onNode(hasSetTextAction()).performScrollTo().performTextInput(org.imdtv.iptvtv.data.vpn.OpenVpnConfigTest.SAMPLE); rule.onNodeWithText("Save").performScrollTo().performClick()
        rule.waitUntil(5000) { rule.onAllNodes(hasText("Username")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("OpenVPN · nl.example.com").assertExists()
        fun fill(row: String, text: String) {
            rule.onNodeWithText(row).performScrollTo().performClick()
            rule.onNode(hasSetTextAction()).performScrollTo().performTextInput(text); rule.onNodeWithText("Save").performScrollTo().performClick(); rule.waitForIdle()
        }
        fill("Username", "viewer"); rule.waitUntil(5000) { vpns.user(picked) == "viewer" }
        rule.onNodeWithText("Username").performScrollTo(); picture("vpn-phone-openvpn")
        fill("Password", "secret")
        rule.waitUntil(5000) { vpns.login(picked) }
    }

    @Test fun aTvSaysWhereToGetOne() { show(phone = false); picture("vpn-shop-tv"); rule.onNodeWithText("Order Veil VPN in our store, GhostCable.vip/p/veil-vpn.", substring = true).assertIsDisplayed() }

    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi") fun aPhoneOpensTheShop() {
        show(phone = true); picture("vpn-shop-phone")
        rule.onNodeWithText("No VPN yet?").performScrollTo().performClick()
        assertEquals("https://ghostcable.vip/p/veil-vpn", org.robolectric.Shadows.shadowOf(rule.activity).nextStartedActivity.dataString)
    }

    @Test fun aPlaylistWhoseVpnIsntHereSaysSo() {
        picked = "0011223344556677"
        rule.setContent { VpnRow(vpns, picked) { picked = it } }
        rule.onNodeWithText("This playlist's VPN isn't on this device", substring = true).assertExists()
        assertEquals("not switched off by itself", "0011223344556677", picked)
    }

    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi") fun aPhonePastesTheFile() {
        show(phone = true); picture("vpn-phone")
        rule.onNodeWithText("Paste the file's text").performScrollTo().performClick()
        rule.onNode(hasSetTextAction()).performScrollTo().performTextInput("hello"); rule.onNodeWithText("Save").performScrollTo().performClick()
        rule.waitUntil(5000) { rule.onAllNodes(hasText("This isn't a complete WireGuard or OpenVPN file.")).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(picked.isEmpty())
        rule.onNodeWithText("Paste the file's text").performScrollTo().performClick()
        rule.onNode(hasSetTextAction()).performScrollTo().performTextInput(VpnsTest.SAMPLE); rule.onNodeWithText("Save").performScrollTo().performClick()
        rule.waitUntil(5000) { picked.isNotEmpty() }
        assertEquals("vpn.example.com", vpns.list.value.single().name); rule.waitForIdle(); picture("vpn-phone-added")
        rule.onNodeWithText("Close").performScrollTo().performClick(); assertTrue(closed)
    }
}
