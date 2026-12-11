package app.camdeck.lights

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Collections

class LegacyKasaTest {

    /** A switch on localhost: answers each request with [handler] (null = read the request and hang up without answering). */
    private class FakeSwitch(private val handler: (JSONObject) -> JSONObject?) : AutoCloseable {
        private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        val seen: MutableList<JSONObject> = Collections.synchronizedList(ArrayList())
        val port: Int get() = server.localPort

        init {
            Thread {
                while (!server.isClosed) {
                    try {
                        server.accept().use { s ->
                            val input = DataInputStream(s.getInputStream())
                            val n = input.readInt()
                            val buf = ByteArray(n)
                            input.readFully(buf)
                            val req = JSONObject(String(LegacyCodec.decrypt(buf), Charsets.UTF_8))
                            seen.add(req)
                            val resp = handler(req)
                            if (resp != null) {
                                s.getOutputStream().write(LegacyCodec.frame(resp.toString()))
                                s.getOutputStream().flush()
                            }
                        }
                    } catch (_: Exception) {
                    }
                }
            }.apply { isDaemon = true; start() }
        }

        override fun close() = server.close()
    }

    private fun client(f: FakeSwitch) = LegacyKasaClient("127.0.0.1", f.port, 3_000)

    private fun cmdOf(req: JSONObject): Pair<String, String> {
        val module = req.keys().next()
        return module to req.getJSONObject(module).keys().next()
    }

    // ------------------------------------------------------------ codec

    @Test
    fun encryptStartsWithTheKnownBytes() {
        // 171 xor '{' = 0xD0, then 0xD0 xor '"' = 0xF2: the well-known start of every legacy request.
        val e = LegacyCodec.encrypt("{\"system\"".toByteArray())
        assertEquals(0xD0.toByte(), e[0])
        assertEquals(0xF2.toByte(), e[1])
    }

    @Test
    fun decryptUndoesEncrypt() {
        val plain = "{\"system\":{\"get_sysinfo\":{}}} \u05E9\u05D1\u05EA".toByteArray(Charsets.UTF_8)
        assertArrayEquals(plain, LegacyCodec.decrypt(LegacyCodec.encrypt(plain)))
    }

    @Test
    fun frameHasTheBodyLengthFirst() {
        val json = "{\"a\":1}"
        val f = LegacyCodec.frame(json)
        assertEquals(4 + json.length, f.size)
        assertEquals(json.length, java.nio.ByteBuffer.wrap(f, 0, 4).int)
        assertEquals(json, String(LegacyCodec.decrypt(f.copyOfRange(4, f.size))))
    }

    // ------------------------------------------------------------ rules

    @Test
    fun daysAreSundayFirst() {
        // Dec 11 2026 is a Friday.
        val r = LegacyRules.once("camdeck:t", true, LocalDateTime.of(2026, 12, 11, 16, 10))
        assertEquals("[0,0,0,0,0,1,0]", r.getJSONArray("wday").toString())
        assertEquals("[1,0,0,0,0,0,1]", LegacyRules.wday(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)).toString())
    }

    @Test
    fun onceHasTheTestedShape() {
        val r = LegacyRules.once("camdeck:t", true, LocalDateTime.of(2026, 12, 11, 16, 10))
        assertEquals(0, r.getInt("repeat"))
        assertEquals(970, r.getInt("smin"))
        assertEquals(1, r.getInt("sact"))
        assertEquals(1000, r.getJSONObject("s_dimmer").getInt("transition_period"))
        assertEquals(2026, r.getInt("year"))
        assertEquals(12, r.getInt("month"))
        assertEquals(11, r.getInt("day"))
        assertEquals(-1, r.getInt("eact"))
        val off = LegacyRules.once("camdeck:t", false, LocalDateTime.of(2026, 12, 11, 23, 59))
        assertEquals(0, off.getInt("sact"))
        assertFalse(off.has("s_dimmer"))
        assertEquals(1439, off.getInt("smin"))
    }

    @Test
    fun storedRuleMatchesDespiteTheFieldsTheSwitchDrops() {
        val sent = LegacyRules.weekly("camdeck:w", true, setOf(DayOfWeek.FRIDAY), 1010, LocalDate.of(2026, 12, 11))
        // What the switch keeps of a weekly rule: no date, no end-time fields, enable stored as a number.
        val stored = JSONObject()
            .put("id", "ABC").put("name", "camdeck:w").put("enable", 1).put("repeat", 1)
            .put("wday", JSONArray("[0,0,0,0,0,1,0]")).put("stime_opt", 0).put("smin", 1010).put("sact", 1)
            .put("s_dimmer", JSONObject().put("transition_period", 1000))
        assertTrue(LegacyRules.matches(sent, stored))
        assertFalse(LegacyRules.matches(sent, JSONObject(stored.toString()).put("smin", 1011)))
        assertFalse(LegacyRules.matches(sent, JSONObject(stored.toString()).put("wday", JSONArray("[0,0,0,0,1,0,0]"))))
        assertFalse(LegacyRules.matches(sent, JSONObject(stored.toString()).put("sact", 0)))
    }

    @Test
    fun sunsetRuleIgnoresTheTimeTheSwitchFillsIn() {
        val sent = LegacyRules.weeklySunset("camdeck:s", true, setOf(DayOfWeek.FRIDAY), -18, LocalDate.of(2026, 12, 10))
        val stored = JSONObject(sent.toString()).put("smin", 970).put("id", "X")
        stored.remove("year")
        assertTrue(LegacyRules.matches(sent, stored))
        assertFalse(LegacyRules.matches(sent, JSONObject(stored.toString()).put("soffset", -17)))
    }

    @Test
    fun oneTimeRuleComparesItsDateAndIsSpentOnceFired() {
        val sent = LegacyRules.once("camdeck:o", false, LocalDateTime.of(2026, 12, 12, 18, 0))
        val stored = JSONObject(sent.toString()).put("id", "Y")
        assertTrue(LegacyRules.matches(sent, stored))
        assertFalse(LegacyRules.matches(sent, JSONObject(stored.toString()).put("day", 13)))
        assertFalse(LegacyRules.isSpent(stored))
        val fired = JSONObject(stored.toString()).put("enable", 0)
        assertFalse(LegacyRules.matches(sent, fired))
        assertTrue(LegacyRules.isSpent(fired))
        assertFalse("a rule made in another app is never ours", LegacyRules.isSpent(JSONObject(fired.toString()).put("name", "Kasa")))
    }

    // ------------------------------------------------------------ client against a fake switch

    @Test
    fun readsSysinfoAndRules() {
        FakeSwitch { req ->
            when (cmdOf(req)) {
                "system" to "get_sysinfo" -> JSONObject("{\"system\":{\"get_sysinfo\":{\"model\":\"HS220(US)\",\"relay_state\":0,\"brightness\":40,\"err_code\":0}}}")
                "schedule" to "get_rules" -> JSONObject("{\"schedule\":{\"get_rules\":{\"rule_list\":[{\"id\":\"A\",\"name\":\"camdeck:x\"}],\"enable\":1,\"err_code\":0}}}")
                else -> null
            }
        }.use { f ->
            val c = client(f)
            assertEquals("HS220(US)", c.sysinfo().getString("model"))
            val r = c.rules()
            assertTrue(r.enabled)
            assertEquals(1, r.list.size)
            assertEquals("A", r.list[0].getString("id"))
        }
    }

    @Test
    fun addReturnsTheSwitchesIdAndSendsTheRuleUnwrapped() {
        FakeSwitch { JSONObject("{\"schedule\":{\"add_rule\":{\"id\":\"NEWID\",\"err_code\":0}}}") }.use { f ->
            val rule = LegacyRules.once("camdeck:t", true, LocalDateTime.of(2026, 12, 11, 16, 10))
            assertEquals("NEWID", client(f).addRule(rule))
            val sent = f.seen.single().getJSONObject("schedule").getJSONObject("add_rule")
            assertEquals("camdeck:t", sent.getString("name"))
            assertFalse("the tested switches want the bare rule, not {rule: ...}", sent.has("rule"))
        }
    }

    @Test
    fun aRefusedCommandCarriesTheSwitchesCode() {
        FakeSwitch { JSONObject("{\"schedule\":{\"delete_rule\":{\"err_code\":-3,\"err_msg\":\"invalid argument\"}}}") }.use { f ->
            try {
                client(f).deleteRule("A")
                fail("expected an error")
            } catch (e: TpLinkException) {
                assertEquals(-3, e.code)
            }
        }
    }

    @Test
    fun aLostAnswerToAChangeIsAmbiguousAndToAReadIsNoAnswer() {
        FakeSwitch { null }.use { f ->
            val c = client(f)
            try {
                c.addRule(LegacyRules.once("camdeck:t", true, LocalDateTime.of(2026, 12, 11, 16, 10)))
                fail("expected an error")
            } catch (e: TpLinkException) {
                assertEquals(TpLinkClient.ERR_AMBIGUOUS, e.code)
            }
            try {
                c.sysinfo()
                fail("expected an error")
            } catch (e: TpLinkException) {
                assertEquals(TpLinkClient.ERR_HTTP, e.code)
            }
        }
    }

    @Test
    fun nothingListeningIsNoAnswer() {
        val port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        try {
            LegacyKasaClient("127.0.0.1", port, 1_000).sysinfo()
            fail("expected an error")
        } catch (e: TpLinkException) {
            assertEquals(TpLinkClient.ERR_HTTP, e.code)
        }
    }

    private fun dimmer(on: Int, level: IntArray) = FakeSwitch { req ->
        when (cmdOf(req)) {
            "system" to "get_sysinfo" ->
                JSONObject().put("system", JSONObject().put("get_sysinfo", JSONObject().put("relay_state", on).put("brightness", level[0]).put("err_code", 0)))
            "smartlife.iot.dimmer" to "set_brightness" -> {
                level[0] = req.getJSONObject("smartlife.iot.dimmer").getJSONObject("set_brightness").getInt("brightness")
                JSONObject("{\"smartlife.iot.dimmer\":{\"set_brightness\":{\"err_code\":0}}}")
            }
            else -> null
        }
    }

    @Test
    fun presetWhileOffSetsAndChecksTheLevel() {
        val level = intArrayOf(40)
        dimmer(0, level).use { f ->
            assertEquals(LegacyKasaClient.Preset.DONE, client(f).presetBrightnessWhileOff(70))
            assertEquals(70, level[0])
        }
    }

    @Test
    fun presetNeverTouchesALitLight() {
        val level = intArrayOf(40)
        dimmer(1, level).use { f ->
            assertEquals(LegacyKasaClient.Preset.LIGHT_IS_ON, client(f).presetBrightnessWhileOff(70))
            assertEquals(40, level[0])
            assertTrue(f.seen.none { cmdOf(it).second == "set_brightness" })
        }
    }
}
