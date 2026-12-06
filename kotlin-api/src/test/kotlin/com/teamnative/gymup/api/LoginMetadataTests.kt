package com.teamnative.gymup.api

import com.teamnative.gymup.core.JwtService
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate

class LoginMetadataTests {
    private val jdbc = Mockito.mock(JdbcTemplate::class.java)
    private val service = AccountService(jdbc, Mockito.mock(JwtService::class.java))

    @Test
    fun `first and last allowed attempts return remaining budget`() {
        Mockito.`when`(jdbc.queryForMap(anyString(), anyString()))
            .thenReturn(mapOf("attempts" to 1, "retry_after_seconds" to 900))
            .thenReturn(mapOf("attempts" to 30, "retry_after_seconds" to 300))
        assertEquals(29, service.throttle("test-address"))
        assertEquals(0, service.throttle("test-address"))
    }

    @Test
    fun `locked attempt exposes remaining wait and retry header`() {
        Mockito.`when`(jdbc.queryForMap(anyString(), anyString()))
            .thenReturn(mapOf("attempts" to 31, "retry_after_seconds" to 240))
        val error = assertThrows(ApiException::class.java) { service.throttle("locked-address") }
        val response = ApiExceptionHandler().handleApiException(error)
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, response.statusCode)
        assertEquals("240", response.headers.getFirst("Retry-After"))
        assertEquals(0, response.body!!.detail.remainingAttempts)
        assertEquals(240, response.body!!.detail.retryAfterSeconds)
    }

    @Test
    fun `invalid credentials carry remaining count without revealing account existence`() {
        Mockito.`when`(jdbc.queryForList(anyString(), anyString())).thenReturn(emptyList())
        val error = assertThrows(ApiException::class.java) {
            service.login(Credentials("missing@example.test", "incorrect-password"), 17)
        }
        assertEquals(HttpStatus.UNAUTHORIZED, error.status)
        assertEquals("INVALID_CREDENTIALS", error.code)
        assertEquals(17, error.remainingAttempts)
        assertNull(error.retryAfterSeconds)
    }
}
