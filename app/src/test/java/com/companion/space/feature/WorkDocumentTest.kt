package com.companion.space.feature

import android.content.Intent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import com.companion.space.feature.together.WorkRoomWebEnhancer
import com.companion.space.ui.components.WebDocumentRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WorkDocumentTest {
    private class Registry : ActivityResultRegistry() {
        val calls = mutableListOf<Int>()
        var fail = false

        override fun <I, O> onLaunch(
            requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?,
        ) {
            if (fail) error("No activity")
            calls.add(requestCode)
        }
    }

    @Test
    fun delayedPickerResultCannotSatisfyANewDocument() {
        val registry = Registry()
        val files = WebDocumentRequest(registry, ActivityResultContracts.StartActivityForResult())
        val outcomes = mutableListOf<Int?>()
        files.launch(Any(), Intent()) { outcomes.add(it?.resultCode) }
        files.cancel()
        files.cancel()
        files.launch(Any(), Intent()) { outcomes.add(it?.resultCode) }
        registry.dispatchResult(registry.calls[0], 1, null)
        assertEquals(listOf<Int?>(null), outcomes)
        registry.dispatchResult(registry.calls[1], 2, null)
        files.cancel()
        assertEquals(listOf(null, 2), outcomes)
    }

    @Test
    fun permissionCancellationAndFailedLaunchAreTerminal() {
        val registry = Registry()
        val permissions = WebDocumentRequest(registry, ActivityResultContracts.RequestMultiplePermissions())
        val old = Any()
        val outcomes = mutableListOf<Boolean>()
        permissions.launch(old, arrayOf("audio")) { error("Already cancelled by web page") }
        permissions.forget(old)
        permissions.launch(Any(), arrayOf("audio")) { outcomes.add(it?.get("audio") == true) }
        permissions.forget(old)
        registry.dispatchResult(registry.calls[0], mapOf("audio" to true))
        assertTrue(outcomes.isEmpty())
        registry.dispatchResult(registry.calls[1], mapOf("audio" to true))
        registry.fail = true
        permissions.launch(Any(), arrayOf("audio")) { outcomes.add(it != null) }
        assertEquals(listOf(true, false), outcomes)
    }

    @Test
    fun explicitAliasesAndServerNamesAreDifferentInputs() {
        listOf("Jo", "Lee-Anne", "Robin", "小羽").forEach {
            assertFalse(WorkRoomWebEnhancer.looksLikeRawPersonaSlug(it))
        }
        assertTrue(WorkRoomWebEnhancer.looksLikeRawPersonaSlug("linwan_01"))
        val script = WorkRoomWebEnhancer.buildPolishScript("Robin", false, customRoleAliasSet = true)
        assertTrue(script.contains("update(\"Robin\", true)"))
        assertFalse(script.contains("document.body"))
        assertTrue(script.contains("pagehide"))
    }
}
