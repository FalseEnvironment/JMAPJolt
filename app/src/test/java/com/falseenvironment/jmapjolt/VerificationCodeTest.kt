package com.falseenvironment.jmapjolt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VerificationCodeTest {

    @Test
    fun findsNumericCodesNearTheirLabel() {
        assertEquals(
            "557260",
            VerificationCode.find("557 260 is your Instagram recovery code", ""),
        )
        assertEquals(
            "304627",
            VerificationCode.find("", "Bitte gebe folgenden Bestätigungs-Code ein: 3 0 4 6 2 7 Gebe diesen"),
        )
        assertEquals("123456", VerificationCode.find("", "Your code: 123-456"))
        assertEquals("482913", VerificationCode.find("Your code is 482913", ""))
        assertEquals("2013", VerificationCode.find("", "Your code is 2013"))
    }

    @Test
    fun findsAlphanumericCodes() {
        assertEquals(
            "6ZA-BRE",
            VerificationCode.find("Slack confirmation code: 6ZA-BRE", ""),
        )
        assertEquals(
            "9FQ3P",
            VerificationCode.find("", "Here is the Steam Guard code you need to login: 9FQ3P"),
        )
        assertEquals(
            "Y9DG2",
            VerificationCode.find("", "Bitte verwenden Sie den folgenden Steam-Guard-Code:\n\nAnmeldecode\nY9DG2"),
        )
    }

    @Test
    fun ignoresTruncatedPreviewsAndIds() {
        assertNull(VerificationCode.find("", "Your code is 1234..."))
        assertNull(
            VerificationCode.find(
                "",
                "Your verification code was sent. Request ffacd0b43b97d-4887a30a5a2si2098f4f",
            ),
        )
        assertNull(
            VerificationCode.find("", "Rejected with code 550 (5.1.1) after 48291733 ms"),
        )
        assertNull(VerificationCode.find("", "Your Login Passcode for KI Palooza 2026"))
    }

    @Test
    fun picksTheCodeNotTheAccountNumber() {
        assertEquals(
            "482913",
            VerificationCode.find(
                "Your code is 482913",
                "Your verification code for account 5512345 is below",
            ),
        )
        assertEquals(
            "482913",
            VerificationCode.find("", "Your verification code for account 12345678 is 482913."),
        )
    }

    @Test
    fun recognisesOtherLanguages() {
        assertEquals("482913", VerificationCode.find("", "Tu código de verificación es 482913"))
        assertEquals("482913", VerificationCode.find("", "Twój kod weryfikacyjny: 482913"))
        assertEquals("482913", VerificationCode.find("", "Ваш код подтверждения: 482913"))
        assertEquals("482913", VerificationCode.find("", "您的验证码是 482913"))
    }

    @Test
    fun onlyFreshCodesAreWorthShowing() {
        val now = 1_000_000_000_000L
        assertTrue(VerificationCode.isFresh(now - 60_000L, now))
        assertTrue(VerificationCode.isFresh(now + 60_000L, now))
        assertFalse(VerificationCode.isFresh(now - VerificationCode.MAX_AGE_MS - 1L, now))
        assertFalse(VerificationCode.isFresh(0L, now))
    }
}
