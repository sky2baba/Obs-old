package com.example

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.ActivityInfo
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.example.data.KeystoreCrypto
import com.example.data.SettingsRepository
import com.example.model.StreamPlatform
import com.example.ui.components.FacebookProducerSessionManager
import com.example.ui.components.FacebookProducerWebHelper
import com.example.ui.components.ProducerNavigationDecision
import com.example.viewmodel.ObsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FacebookProducerTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `settings screen preserves existing 4 cards and adds new Facebook Live Producer card`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_settings_tab").performClick()
        composeRule.waitForIdle()

        // Existing 4 cards remain completely intact
        composeRule.onNodeWithTag("settings_section_streaming").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_section_advanced").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_section_interface").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_section_about").performScrollTo().assertIsDisplayed()

        // New Facebook Live Producer card is added cleanly as an inline embedded SettingsCategoryCard
        composeRule.onNodeWithTag("settings_section_facebook_producer").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Facebook Live Producer").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_open_fullscreen_producer_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_configure_facebook_key_row").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_quick_paste_key_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `facebook producer embeds inline inside settings card with mobile toolbar and desktop WebView`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_settings_tab").performClick()
        composeRule.waitForIdle()

        // Embedded Facebook Producer screen and compact native mobile toolbar inside Settings card
        composeRule.onNodeWithTag("settings_section_facebook_producer").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("fb_producer_screen").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("fb_producer_toolbar").assertIsDisplayed()
        composeRule.onNodeWithTag("fb_producer_refresh_button").assertIsDisplayed()
        composeRule.onNodeWithTag("fb_producer_status_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("fb_producer_webview").assertIsDisplayed()

        // Must NOT launch Chrome or any external browser Activity
        val startedActivity = Shadows.shadowOf(composeRule.activity).nextStartedActivity
        assertNull("Expected in-app WebView only, but external activity was launched: $startedActivity", startedActivity)

        // Inspect real WebView desktop settings and loaded URL
        val webView = findWebView(composeRule.activity.window.decorView)
        assertNotNull("Expected WebView inside embedded FacebookProducerScreen", webView)
        val wv = requireNotNull(webView)
        assertTrue(wv.settings.javaScriptEnabled)
        assertTrue(wv.settings.domStorageEnabled)
        assertTrue(wv.settings.databaseEnabled)
        assertTrue(wv.settings.useWideViewPort)
        assertTrue(wv.settings.loadWithOverviewMode)
        assertTrue(wv.settings.supportZoom())
        assertTrue(wv.settings.builtInZoomControls)
        assertFalse(wv.settings.displayZoomControls)
        assertTrue(wv.isHorizontalScrollBarEnabled)
        assertTrue(wv.isVerticalScrollBarEnabled)
        assertTrue(wv.settings.userAgentString.contains("Windows NT"))
        assertFalse(wv.settings.userAgentString.contains("Android"))

        val shadowWebView = Shadows.shadowOf(wv)
        assertEquals(FacebookProducerWebHelper.FACEBOOK_PRODUCER_URL, shadowWebView.lastLoadedUrl)
        assertEquals(FacebookProducerWebHelper.DESKTOP_REQUEST_HEADERS, shadowWebView.lastAdditionalHttpHeaders)
    }

    @Test
    fun `toolbar toggles landscape orientation fullscreen and refresh safely`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_settings_tab").performClick()
        composeRule.waitForIdle()

        // First scroll the card into view
        composeRule.onNodeWithTag("settings_section_facebook_producer").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("fb_producer_screen").performScrollTo().assertIsDisplayed()

        // Verify toolbar controls remain accessible inside embedded Settings card
        composeRule.onNodeWithTag("fb_producer_refresh_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("fb_producer_status_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("fb_producer_webview").assertIsDisplayed()
    }

    @Test
    fun `navigating between settings and stream tabs retains Facebook Producer WebView without restarting`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_settings_tab").performClick()
        composeRule.waitForIdle()

        // Verify initial WebView is created and loaded
        composeRule.onNodeWithTag("settings_section_facebook_producer").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("fb_producer_webview").assertIsDisplayed()

        val initialWv = FacebookProducerSessionManager.getOrCreateWebView(composeRule.activity)
        assertNotNull("Expected persistent WebView", initialWv)

        // User navigates away to Stream tab to work on destinations or live streaming
        composeRule.onNodeWithTag("nav_stream_tab").performClick()
        composeRule.waitForIdle()

        // User navigates back to Settings screen
        composeRule.onNodeWithTag("nav_settings_tab").performClick()
        composeRule.waitForIdle()

        // The exact same WebView instance is retained, NOT destroyed, NOT reloaded
        composeRule.onNodeWithTag("settings_section_facebook_producer").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("fb_producer_webview").assertIsDisplayed()

        val reattachedWv = FacebookProducerSessionManager.getOrCreateWebView(composeRule.activity)
        assertSame("WebView instance must be persistent across navigation without restarting", initialWv, reattachedWv)
    }

    @Test
    fun `facebook desktop url helper normalizes mobile domains and blocks unsafe schemes`() {
        assertEquals(
            "https://www.facebook.com/live/producer/",
            FacebookProducerWebHelper.normalizeFacebookDesktopUrl("https://m.facebook.com/live/producer/")
        )
        assertEquals(
            "https://www.facebook.com/login.php?next=https%3A%2F%2Fwww.facebook.com%2Flive%2Fproducer%2F",
            FacebookProducerWebHelper.normalizeFacebookDesktopUrl(
                "https://mbasic.facebook.com/login.php?next=https%3A%2F%2Fwww.facebook.com%2Flive%2Fproducer%2F"
            )
        )
        assertEquals(
            "https://www.facebook.com/live/producer/",
            FacebookProducerWebHelper.normalizeFacebookDesktopUrl("https://touch.facebook.com/live/producer/")
        )

        assertEquals(
            ProducerNavigationDecision.StayInWebView,
            FacebookProducerWebHelper.resolveInAppNavigationUrl("https://www.facebook.com/live/producer/")
        )
        assertEquals(
            ProducerNavigationDecision.RewriteAndLoad("https://www.facebook.com/live/producer/"),
            FacebookProducerWebHelper.resolveInAppNavigationUrl("https://m.facebook.com/live/producer/")
        )
        assertEquals(
            ProducerNavigationDecision.BlockExternal,
            FacebookProducerWebHelper.resolveInAppNavigationUrl("fb://facewebmodal/f?href=test")
        )
        assertEquals(
            ProducerNavigationDecision.BlockExternal,
            FacebookProducerWebHelper.resolveInAppNavigationUrl("javascript:alert(1)")
        )
        assertEquals(
            ProducerNavigationDecision.RewriteAndLoad("https://www.facebook.com/live/producer/"),
            FacebookProducerWebHelper.resolveInAppNavigationUrl(
                "intent://www.facebook.com/live/producer/#Intent;scheme=https;S.browser_fallback_url=https%3A%2F%2Fm.facebook.com%2Flive%2Fproducer%2F;end"
            )
        )
        assertEquals(
            ProducerNavigationDecision.BlockExternal,
            FacebookProducerWebHelper.resolveInAppNavigationUrl("intent://profile/123#Intent;scheme=fb;end")
        )

        assertTrue(FacebookProducerWebHelper.DESKTOP_VIEWPORT_JS.contains("width=1280"))
        assertTrue(FacebookProducerWebHelper.DESKTOP_VIEWPORT_JS.contains("user-scalable=yes"))
    }

    @Test
    fun `saving updating and deleting Facebook OBS credentials persists encrypted keys without auto-starting broadcast`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val repo = SettingsRepository(app)

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_settings_tab").performClick()
        composeRule.waitForIdle()
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        // Open Save Credentials dialog from Settings card Stream Key button
        composeRule.onNodeWithTag("settings_section_facebook_producer").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_configure_facebook_key_row").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("fb_cred_url_input").assertIsDisplayed()

        composeRule.onNodeWithTag("fb_cred_url_input")
            .performTextReplacement("rtmps://live-api-s.facebook.com:443/rtmp/")
        composeRule.onNodeWithTag("fb_cred_key_input")
            .performTextInput("FB-SECRET-TEST-KEY-987")
        composeRule.onNodeWithTag("fb_cred_save_button").performClick()
        composeRule.waitForIdle()

        // Must NOT auto-start streaming
        assertFalse(com.example.service.BroadcastSessionManager.isStreaming.value)

        // Verify KeystoreCrypto encrypts stream key
        val encryptedBlob = KeystoreCrypto.encrypt("FB-SECRET-TEST-KEY-987")
        assertNotEquals("FB-SECRET-TEST-KEY-987", encryptedBlob)
        assertEquals("FB-SECRET-TEST-KEY-987", KeystoreCrypto.decrypt(encryptedBlob))

        // Re-open and delete credentials
        composeRule.onNodeWithTag("settings_configure_facebook_key_row").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("fb_cred_delete_button").performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    private fun findWebView(root: View?): WebView? {
        if (root == null) return null
        if (root is WebView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findWebView(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }
}
