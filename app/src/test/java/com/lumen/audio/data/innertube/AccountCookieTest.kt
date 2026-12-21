package com.lumen.audio.data.innertube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountCookieTest {
    @Test fun normalizesCookieHeadersAndMultilineCopiedPairs() {
        assertEquals(
            "SAPISID=secret; HSID=session",
            AccountManager.parseAndNormalizeCookie("Cookie: SAPISID=secret; HSID=session")
        )
        assertEquals(
            "SAPISID=secret; HSID=session",
            AccountManager.parseAndNormalizeCookie("SAPISID=secret\nHSID=session")
        )
    }

    @Test fun wrapsRawSapisidAsSupportedCookiePairs() {
        assertEquals(
            "SAPISID=secret; __Secure-3PAPISID=secret",
            AccountManager.parseAndNormalizeCookie("secret")
        )
        assertTrue(AccountManager.hasEssentialCookies(AccountManager.parseAndNormalizeCookie("secret")))
    }

    @Test fun essentialCookieCheckUsesCookieNames() {
        assertTrue(AccountManager.hasEssentialCookies("HSID=x; __Secure-3PAPISID=y"))
        assertTrue(AccountManager.hasEssentialCookies("SID=x"))
        assertFalse(AccountManager.hasEssentialCookies("NOTSAPISID=x; OTHER=SID=y"))
        assertFalse(AccountManager.hasEssentialCookies("HSID=x; LSID=y"))
    }
}
