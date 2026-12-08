package com.teamnative.gymup.api

import com.teamnative.gymup.core.JwtAuthenticationInterceptor
import com.teamnative.gymup.db.DomainRecord
import com.teamnative.gymup.db.DomainStore
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.mock.web.MockHttpServletRequest
import java.time.Instant

class PreviousSessionTests {
    @Test
    fun `latest completed session supplies all sets without pulling older personal best`() {
        val store = Mockito.mock(DomainStore::class.java)
        fun session(id: String, end: String, weight: Int) = DomainRecord(id, "owner", mutableMapOf(
            "status" to "COMPLETED", "endedAt" to end,
            "sets" to listOf(mapOf("exerciseId" to "bench", "setIndex" to 2, "weight" to weight, "reps" to 7, "completedAt" to end),
                mapOf("exerciseId" to "bench", "setIndex" to 1, "weight" to 10, "reps" to 8, "completedAt" to end)),
        ), Instant.parse(end), Instant.parse(end))
        Mockito.`when`(store.list("owner", "workout")).thenReturn(listOf(session("old", "2026-12-01T00:00:00Z", 999), session("latest", "2026-12-07T00:00:00Z", 20)))
        val req = MockHttpServletRequest().apply { setAttribute(JwtAuthenticationInterceptor.USER_ID_ATTRIBUTE, "owner") }
        val result = WorkoutController(store).previousRecord("bench", req, null)
        assertEquals("latest", result["workoutId"])
        assertEquals(20, result["weight"])
        assertEquals(2, result["setIndex"])
        assertEquals(listOf(1, 2), (result["sets"] as List<*>).map { (it as Map<*, *>)["setIndex"] })
        assertEquals(emptyList<Any>(), WorkoutController(store).previousRecord("unknown", req, null)["sets"])
    }
}
