package app.camdeck.zemer

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ZemerRulesTest {
    private val ok = setOf("avraham fried", "benny friedman", "\u05D0\u05D1\u05E8\u05D4\u05DD \u05E4\u05E8\u05D9\u05D3")

    @Test fun names_are_compared_without_case_extra_spaces_or_direction_marks() {
        assertEquals("avraham fried", ZemerRules.normalize("  Avraham   FRIED\u200F "))
        assertEquals("", ZemerRules.normalize(" \u200E "))
    }

    @Test fun a_credit_is_approved_when_every_artist_in_it_is() {
        assertTrue(ZemerRules.isApproved("Avraham Fried", ok))
        assertTrue(ZemerRules.isApproved("avraham fried, Benny Friedman", ok))
        assertFalse(ZemerRules.isApproved("Avraham Fried, Someone Else", ok))
        assertFalse(ZemerRules.isApproved("Someone Else", ok))
    }

    @Test fun an_empty_credit_or_empty_list_approves_nothing() {
        assertFalse(ZemerRules.isApproved("", ok))
        assertFalse(ZemerRules.isApproved("   ", ok))
        assertFalse(ZemerRules.isApproved("Avraham Fried", emptySet()))
    }

    @Test fun a_name_that_contains_a_comma_is_approved_as_a_whole() {
        assertTrue(ZemerRules.isApproved("Fried, Avraham", setOf("fried, avraham")))
    }

    @Test fun hebrew_names_match_with_direction_marks_around_them() {
        assertTrue(ZemerRules.isApproved("\u200F\u05D0\u05D1\u05E8\u05D4\u05DD \u05E4\u05E8\u05D9\u05D3\u200E", ok))
    }

    @Test fun may_play_follows_the_guard_the_pin_the_authorization_and_the_list() {
        assertTrue(ZemerRules.mayPlay("Nobody", ok, unlocked = false, authorized = false, guard = false))
        assertFalse(ZemerRules.mayPlay("Nobody", ok, unlocked = false, authorized = false, guard = true))
        assertTrue(ZemerRules.mayPlay("Nobody", ok, unlocked = true, authorized = false, guard = true))
        assertTrue(ZemerRules.mayPlay("Nobody", ok, unlocked = false, authorized = true, guard = true))
        assertTrue(ZemerRules.mayPlay("Avraham Fried", ok, unlocked = false, authorized = false, guard = true))
        assertFalse(ZemerRules.mayPlay("", ok, unlocked = false, authorized = false, guard = true))
    }

    @Test fun a_pin_is_four_to_eight_digits() {
        assertTrue(PinHash.validPin("1234"))
        assertTrue(PinHash.validPin("12345678"))
        assertFalse(PinHash.validPin("123"))
        assertFalse(PinHash.validPin("123456789"))
        assertFalse(PinHash.validPin("12a4"))
        assertFalse(PinHash.validPin(""))
    }

    @Test fun a_pin_is_checked_against_its_salted_hash() {
        val salt = PinHash.newSalt()
        val h = PinHash.hash("4821", salt)
        assertTrue(PinHash.verify("4821", salt, h))
        assertFalse(PinHash.verify("4822", salt, h))
        assertFalse(PinHash.verify("4821", PinHash.newSalt(), h))
        assertFalse(PinHash.verify("4821", "", h))
        assertFalse(PinHash.verify("4821", salt, ""))
        assertNotEquals("4821", h)
        assertEquals(h, PinHash.hash("4821", salt))
    }

    @Test fun five_wrong_pins_lock_the_keypad_and_the_wait_grows() {
        val l = PinLockout()
        var now = 1_000L
        repeat(4) { assertEquals(0L, l.fail(now)) }
        assertEquals(30_000L, l.fail(now))
        assertEquals(30_000L, l.remainingMs(now))
        assertEquals(20_000L, l.remainingMs(now + 10_000L))
        // Pressing during the lock changes nothing.
        assertEquals(20_000L, l.fail(now + 10_000L))
        now += 31_000L
        assertEquals(0L, l.remainingMs(now))
        repeat(4) { assertEquals(0L, l.fail(now)) }
        assertEquals(60_000L, l.fail(now))
    }

    @Test fun the_wait_never_passes_five_minutes_and_a_right_pin_resets_it() {
        val l = PinLockout()
        var now = 0L
        var last = 0L
        repeat(8) {
            repeat(5) { last = l.fail(now) }
            now += last + 1
        }
        assertEquals(300_000L, last)
        l.ok()
        repeat(4) { assertEquals(0L, l.fail(now)) }
        assertEquals(30_000L, l.fail(now))
    }

    @Test fun settings_survive_being_saved_and_loaded() {
        val c = ZemerConfig(
            true, "salt", "hash", 6,
            listOf(ZemerArtist("UC1", "Avraham Fried", "thumb"), ZemerArtist("UC2", "\u05D0\u05D1\u05E8\u05D4\u05DD", "")),
            15, true,
        )
        assertEquals(c, ZemerConfig.fromJson(JSONObject(c.toJson().toString())))
        assertTrue(c.hasPin)
    }

    @Test fun odd_saved_values_are_made_safe() {
        val c = ZemerConfig.fromJson(JSONObject("""{"relock":500,"plen":2,"hash":"h","salt":"s","ok":[{"i":"","n":"x"},{"i":"a","n":"A"},{"i":"a","n":"A again"}]}"""))
        assertEquals(60, c.relockMinutes)
        assertFalse(c.hasPin)
        assertEquals(listOf("a"), c.approvedNames.toList())
        assertEquals(1, c.approved.size)
        assertFalse(ZemerConfig().enabled)
        assertEquals(10, ZemerConfig().relockMinutes)
    }
}
