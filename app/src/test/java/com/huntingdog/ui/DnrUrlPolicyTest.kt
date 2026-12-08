// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DnrUrlPolicyTest {
    @Test fun officialDnrHttpsHostsAreAllowed() {
        assertTrue(DnrUrlPolicy.isAllowed("https://www.dnr.state.mn.us/regulations/hunting/index.html"))
        assertTrue(DnrUrlPolicy.isAllowed("https://dnr.state.mn.us/lakefind/index.html"))
        assertTrue(DnrUrlPolicy.isAllowed("https://files.dnr.state.mn.us/maps/state.pdf"))
        assertTrue(DnrUrlPolicy.isAllowed("https://water.dnr.state.mn.us/riverwatch"))
        assertTrue(DnrUrlPolicy.isAllowed("HTTPS://WWW.DNR.STATE.MN.US/index.html"))
    }

    @Test fun cleartextAndLookalikeHostsAreBlocked() {
        assertFalse(DnrUrlPolicy.isAllowed("http://www.dnr.state.mn.us/index.html"))
        assertFalse(DnrUrlPolicy.isAllowed("https://dnr.state.mn.us.evil.example/index.html"))
        assertFalse(DnrUrlPolicy.isAllowed("https://evil-dnr.state.mn.us.evil.example/"))
        assertFalse(DnrUrlPolicy.isAllowed("https://www.state.mn.us/portal"))
        assertFalse(DnrUrlPolicy.isAllowed("https://state.mn.us/"))
        assertFalse(DnrUrlPolicy.isAllowed("https://state.mn.us.evil.example/"))
        assertFalse(DnrUrlPolicy.isAllowed("https://mn.gov/"))
        assertFalse(DnrUrlPolicy.isAllowed("https://user:pass@www.dnr.state.mn.us/"))
        assertFalse(DnrUrlPolicy.isAllowed("file:///storage/emulated/0/secret.html"))
        assertFalse(DnrUrlPolicy.isAllowed(""))
        assertFalse(DnrUrlPolicy.isAllowed(null))
        assertFalse(DnrUrlPolicy.isAllowed("not a url"))
    }

    @Test fun hostExtractionReturnsLowercaseHost() {
        assertTrue(DnrUrlPolicy.hostOf("https://WWW.DNR.STATE.MN.US/a?b=1") == "www.dnr.state.mn.us")
        assertTrue(DnrUrlPolicy.hostOf("not a url") == null)
    }
}
