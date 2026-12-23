package com.cappielloantonio.tempo.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PatientLoadErrorPolicyTest {
    @Test
    fun waitsForNetworkOrServerButNotForever() {
        assertTrue(PatientLoadErrorPolicy.shouldRetry(null, 50, 5 * 60_000L))
        assertTrue(PatientLoadErrorPolicy.shouldRetry(502, 50, 5 * 60_000L))
        assertFalse(PatientLoadErrorPolicy.shouldRetry(null, 50, PatientLoadErrorPolicy.MAX_WAIT_MS))
    }

    @Test
    fun givesUpSoonWhenTheServerRefuses() {
        assertTrue(PatientLoadErrorPolicy.shouldRetry(404, 3, 3_000L))
        assertFalse(PatientLoadErrorPolicy.shouldRetry(404, 4, 6_000L))
        assertTrue(PatientLoadErrorPolicy.shouldRetry(429, 4, 6_000L))
    }
}
