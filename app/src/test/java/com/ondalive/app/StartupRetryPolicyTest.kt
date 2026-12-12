package com.ondalive.app

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Test

class StartupRetryPolicyTest {
    @Test
    fun temporaryFailuresBackOffAndStopAfterThreeRetries() {
        listOf(408, 429, 500, 502, 503, 504).forEach { status ->
            assertEquals(1_000L, startupRetryDelayMs(1, httpStatus = status))
            assertEquals(2_000L, startupRetryDelayMs(2, httpStatus = status))
            assertEquals(4_000L, startupRetryDelayMs(3, httpStatus = status))
            assertEquals(C.TIME_UNSET, startupRetryDelayMs(4, httpStatus = status))
        }
        assertEquals(1_000L, startupRetryDelayMs(1, transientNetwork = true))
        assertEquals(C.TIME_UNSET, startupRetryDelayMs(4, transientNetwork = true))
    }

    @Test
    fun forbiddenGetsOneDelayedChanceAndPermanentFailuresStop() {
        assertEquals(2_500L, startupRetryDelayMs(1, httpStatus = 403))
        assertEquals(C.TIME_UNSET, startupRetryDelayMs(2, httpStatus = 403))
        listOf(400, 401, 404, 410).forEach { status ->
            assertEquals(C.TIME_UNSET, startupRetryDelayMs(1, httpStatus = status))
        }
        assertEquals(C.TIME_UNSET, startupRetryDelayMs(1))
    }

    @Test
    fun retryAfterCanLengthenTheWaitButNeverShortensIt() {
        assertEquals(3_000L, startupRetryDelayMs(1, httpStatus = 429, retryAfter = "3"))
        assertEquals(2_000L, startupRetryDelayMs(2, httpStatus = 503, retryAfter = "0"))
        assertEquals(3_000L, startupRetryDelayMs(
            1, httpStatus = 503, retryAfter = "Thu, 01 Jan 1970 00:00:03 GMT", nowMillis = 0L,
        ))
        assertEquals(C.TIME_UNSET, startupRetryDelayMs(1, httpStatus = 429, retryAfter = "6"))
        assertEquals(C.TIME_UNSET, startupRetryDelayMs(1, httpStatus = 503, retryAfter = "unavailable"))
    }
}
