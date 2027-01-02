// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.ic

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.uncoalesced.stickykeys.keyboardcore.ime.FieldKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class CommitStrategySelectorTest {
    private val selector = CommitStrategySelector()

    @Test
    fun `standard native text editor selects StandardComposingStrategy`() {
        val info =
            editorInfo(
                pkg = "com.example.notes",
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
            )
        val (profile, strategy) = selector.select(info)

        assertEquals(EditorQuirkClass.STANDARD, profile.quirkClass)
        assertTrue(strategy is StandardComposingStrategy)
        assertTrue(profile.supportsComposing)
        assertTrue(profile.supportsAutoSpace)
        assertTrue(profile.supportsAutoCorrect)
        assertFalse(profile.isSensitive)
    }

    @Test
    fun `chromium and webview packages select ChromiumWebViewStrategy`() {
        val packages =
            listOf(
                "com.android.chrome",
                "org.chromium.chrome",
                "com.brave.browser",
                "com.microsoft.emmx",
                "com.google.android.webview",
                "com.sec.android.app.sbrowser",
                "com.example.custom.webview",
            )
        packages.forEach { pkg ->
            val (profile, strategy) =
                selector.select(editorInfo(pkg = pkg, inputType = InputType.TYPE_CLASS_TEXT))
            assertEquals("pkg=$pkg", EditorQuirkClass.CHROMIUM_WEBVIEW, profile.quirkClass)
            assertTrue("pkg=$pkg", strategy is ChromiumWebViewStrategy)
            assertTrue("pkg=$pkg", profile.supportsComposing)
        }
    }

    @Test
    fun `messaging apps select ChatEditorStrategy`() {
        val packages =
            listOf(
                "com.whatsapp",
                "com.discord",
                "org.telegram.messenger",
                "org.thoughtcrime.securesms",
                "com.Slack",
                "com.facebook.orca",
            )
        packages.forEach { pkg ->
            val (profile, strategy) =
                selector.select(editorInfo(pkg = pkg, inputType = InputType.TYPE_CLASS_TEXT))
            assertEquals("pkg=$pkg", EditorQuirkClass.CHAT_RICH_TEXT, profile.quirkClass)
            assertTrue("pkg=$pkg", strategy is ChatEditorStrategy)
            assertTrue("pkg=$pkg", profile.supportsComposing)
            assertTrue("pkg=$pkg", profile.supportsAutoSpace)
        }
    }

    @Test
    fun `terminals and ssh clients select TerminalLiteralStrategy`() {
        val packages =
            listOf(
                "com.termux",
                "org.connectbot",
                "com.sonelli.juicessh",
                "com.server.auditor.ssh.client",
                "jackpal.androidterm",
                "com.foxdebug.acode",
            )
        packages.forEach { pkg ->
            val (profile, strategy) =
                selector.select(editorInfo(pkg = pkg, inputType = InputType.TYPE_CLASS_TEXT))
            assertEquals("pkg=$pkg", EditorQuirkClass.TERMINAL_LITERAL, profile.quirkClass)
            assertTrue("pkg=$pkg", strategy is TerminalLiteralStrategy)
            assertFalse("pkg=$pkg", profile.supportsComposing)
            assertFalse("pkg=$pkg", profile.supportsAutoSpace)
            assertFalse("pkg=$pkg", profile.supportsAutoCorrect)
        }
    }

    @Test
    fun `TYPE_NULL and null EditorInfo select TerminalLiteralStrategy`() {
        val nullInfo = selector.select(null)
        assertEquals(EditorQuirkClass.TERMINAL_LITERAL, nullInfo.first.quirkClass)
        assertTrue(nullInfo.first.isTypeNull)
        assertTrue(nullInfo.second is TerminalLiteralStrategy)

        val typeNull =
            selector.select(
                editorInfo(pkg = "com.example.game", inputType = InputType.TYPE_NULL),
            )
        assertEquals(EditorQuirkClass.TERMINAL_LITERAL, typeNull.first.quirkClass)
        assertTrue(typeNull.first.isTypeNull)
        assertFalse(typeNull.first.supportsComposing)
    }

    @Test
    fun `password and PIN fields select TerminalLiteralStrategy and isolate privacy`() {
        val types =
            listOf(
                (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD) to
                    FieldKind.PASSWORD,
                (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) to
                    FieldKind.PASSWORD,
                (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD) to
                    FieldKind.PASSWORD,
                (InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD) to
                    FieldKind.PIN,
            )
        types.forEach { (type, expectedKind) ->
            // Even inside a chat or browser package, password/PIN always wins.
            val (profile, strategy) =
                selector.select(editorInfo(pkg = "com.whatsapp", inputType = type))
            assertEquals(expectedKind, profile.fieldKind)
            assertEquals(EditorQuirkClass.TERMINAL_LITERAL, profile.quirkClass)
            assertTrue(strategy is TerminalLiteralStrategy)
            assertTrue(profile.isSensitive)
            assertTrue(profile.isPrivacyIsolated())
            assertFalse(profile.supportsComposing)
            assertFalse(profile.supportsAutoSpace)
            assertFalse(profile.supportsAutoCorrect)
        }
    }

    @Test
    fun `URI, email, and filter fields select TerminalLiteralStrategy as non-sensitive`() {
        val types =
            listOf(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_FILTER,
            )
        types.forEach { type ->
            val (profile, strategy) =
                selector.select(editorInfo(pkg = "com.android.chrome", inputType = type))
            assertEquals(EditorQuirkClass.TERMINAL_LITERAL, profile.quirkClass)
            assertTrue(strategy is TerminalLiteralStrategy)
            assertTrue(profile.isUriOrEmailOrCode)
            assertFalse(profile.isSensitive)
            assertFalse(profile.supportsComposing)
            assertFalse(profile.supportsAutoCorrect)
        }
    }

    @Test
    fun `NO_SUGGESTIONS prose disables auto-commit without blocking strip predictions`() {
        val type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        val (profile, strategy) =
            selector.select(editorInfo(pkg = "com.example.notes", inputType = type))
        assertEquals(EditorQuirkClass.STANDARD, profile.quirkClass)
        assertTrue(strategy is StandardComposingStrategy)
        assertFalse(profile.isUriOrEmailOrCode)
        assertFalse(profile.isSensitive)
        assertTrue(profile.isNoSuggestions)
        assertFalse(profile.supportsAutoCorrect)
    }

    private fun editorInfo(
        pkg: String,
        inputType: Int,
        imeOptions: Int = 0,
    ): EditorInfo =
        EditorInfo().apply {
            packageName = pkg
            this.inputType = inputType
            this.imeOptions = imeOptions
        }
}
