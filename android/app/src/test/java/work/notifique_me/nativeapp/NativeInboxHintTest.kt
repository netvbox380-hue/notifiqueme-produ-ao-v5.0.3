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
        assertEquals(id, NativeInboxHint.parse(hint))
        assertEquals(id, NativeInboxHint.parse(hint))
        assertNull(NativeInboxHint.parse(hint + ("title" to "unexpected")))
        assertNull(NativeInboxHint.parse(hint + ("kind" to "unknown")))
        assertNull(NativeInboxHint.parse(hint + ("installationId" to id.uppercase())))
        assertNull(NativeInboxHint.parse(hint + ("installationId" to "invalid")))
        assertNull(NativeInboxHint.parse(emptyMap()))
    }

    @Test fun requiresMatchingAuthenticatedInstallation() {
        assertFalse(NativeInboxHint.admits(hint, null))
        assertFalse(NativeInboxHint.admits(hint, other))
        assertTrue(NativeInboxHint.admits(hint, id))
        assertTrue(NativeInboxHint.admits(hint, id))
    }
}
