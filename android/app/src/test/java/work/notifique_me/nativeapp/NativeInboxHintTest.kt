package work.notifique_me.nativeapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeInboxHintTest {
    private val id = "a0123456-1234-4321-abcd-0123456789ab"
    private val other = "b0123456-1234-4321-abcd-0123456789ab"
    private val hint = mapOf("kind" to "inbox_changed", "installationId" to id)

    @Test fun acceptsOnlyExactDataContract() {
        assertEquals(id, NativeInboxHint.parse(hint, false))
        assertEquals(id, NativeInboxHint.parse(hint, true))
        assertNull(NativeInboxHint.parse(hint + ("title" to "unexpected"), false))
        assertNull(NativeInboxHint.parse(hint + ("kind" to "unknown"), false))
        assertNull(NativeInboxHint.parse(hint + ("installationId" to id.uppercase()), false))
        assertNull(NativeInboxHint.parse(hint + ("installationId" to "invalid"), false))
        assertNull(NativeInboxHint.parse(emptyMap(), false))
    }

    @Test fun requiresMatchingAuthenticatedInstallation() {
        assertFalse(NativeInboxHint.admits(hint, false, null))
        assertFalse(NativeInboxHint.admits(hint, false, other))
        assertTrue(NativeInboxHint.admits(hint, true, id))
        assertTrue(NativeInboxHint.admits(hint, false, id))
    }
}
