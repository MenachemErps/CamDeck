package app.camdeck.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Review LR-1: secrets inside JSON (error bodies, settings) must be hidden too. */
class LogRedactorJsonTest {
    @Test fun jsonPasswordIsHidden() =
        assertEquals("{\"user\":\"a\",\"password\":\"***\"}", LogRedactor.redact("{\"user\":\"a\",\"password\":\"hunter2\"}"))

    @Test fun jsonWithSpacesAroundTheColon() =
        assertEquals("{\"apiKey\" : \"***\"}", LogRedactor.redact("{\"apiKey\" : \"abc123\"}"))

    @Test fun quotedValueWithSpacesIsHiddenWhole() {
        val r = LogRedactor.redact("{\"secret\":\"correct horse battery staple\",\"x\":1}")
        assertFalse(r.contains("horse"))
        assertFalse(r.contains("staple"))
        assertEquals("{\"secret\":\"***\",\"x\":1}", r)
    }

    @Test fun escapedQuoteInsideTheValue() {
        val r = LogRedactor.redact("{\"token\":\"ab\\\"cd\",\"n\":2}")
        assertFalse(r.contains("cd"))
        assertEquals("{\"token\":\"***\",\"n\":2}", r)
    }

    @Test fun xApiKeyAndAccessTokenInJson() {
        val r = LogRedactor.redact("{\"x-api-key\":\"k1\",\"access_token\":\"t1\"}")
        assertFalse(r.contains("k1"))
        assertFalse(r.contains("t1"))
    }

    @Test fun ordinaryJsonIsUntouched() {
        val s = "{\"name\":\"front\",\"passed\":3,\"message\":\"ok\"}"
        assertEquals(s, LogRedactor.redact(s))
    }
}
