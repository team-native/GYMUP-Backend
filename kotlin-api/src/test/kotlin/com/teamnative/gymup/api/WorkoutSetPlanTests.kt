package com.teamnative.gymup.api

import com.teamnative.gymup.core.JwtAuthenticationInterceptor
import com.teamnative.gymup.db.DomainRecord
import com.teamnative.gymup.db.DomainStore
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.mock.web.MockHttpServletRequest
import java.time.Instant

class WorkoutSetPlanTests {
    private val store = Mockito.mock(DomainStore::class.java)
    private val controller = WorkoutController(store)
    private val request = MockHttpServletRequest().apply { setAttribute(JwtAuthenticationInterceptor.USER_ID_ATTRIBUTE, "owner") }
    private val original = mapOf("exercises" to listOf(mapOf("exerciseId" to "bench", "name" to "Bench", "sets" to 3, "weight" to 20, "reps" to 10)))
    private val payload = mutableMapOf<String, Any?>("workoutId" to "w", "routine" to original, "currentExerciseIndex" to 0, "sets" to emptyList<Any>(), "status" to "IN_PROGRESS", "version" to 5)
    private val record = DomainRecord("w", "owner", payload, Instant.now(), Instant.now())

    init {
        Mockito.`when`(store.get("owner", "workout", "w")).thenReturn(record)
        Mockito.`when`(store.list("owner", "workout")).thenReturn(emptyList())
        Mockito.`when`(store.save(Mockito.anyString(), Mockito.anyString(), Mockito.anyMap(), Mockito.anyString())).thenAnswer {
            payload["version"] = (payload["version"] as Number).toInt() + 1
            record
        }
    }

    @Test
    fun `extra set expands session snapshot and next index uses maximum recorded index`() {
        val result = controller.recordSet("w", mapOf("exerciseId" to "bench", "setIndex" to 4, "weight" to 20, "reps" to 10, "expectedVersion" to 5), request)
        assertEquals(4, result["plannedSets"])
        assertEquals(5, controller.nextSet("w", request)["setIndex"])
        assertEquals(3, (original["exercises"] as List<*>).let { (it[0] as Map<*, *>)["sets"] })
        val duplicate = assertThrows(ApiException::class.java) {
            controller.recordSet("w", mapOf("exerciseId" to "bench", "setIndex" to 4, "weight" to 20, "reps" to 10), request)
        }
        assertEquals("DUPLICATE_SET", duplicate.code)
    }

    @Test
    fun `zero recorded sets can be skipped without inventing records`() {
        val result = controller.advanceExercise("w", mapOf("completedExerciseId" to "bench", "expectedVersion" to 5), request)
        assertEquals(3, result["skippedSets"])
        assertEquals("READY_TO_COMPLETE", result["status"])
        assertTrue((payload["sets"] as List<*>).isEmpty())
    }

    @Test
    fun `plan edit changes only session and respects recorded floor`() {
        payload["sets"] = listOf(mapOf("exerciseId" to "bench", "setIndex" to 2))
        val error = assertThrows(ApiException::class.java) {
            controller.updatePlannedSets("w", "bench", mapOf("sets" to 1, "expectedVersion" to 5), request)
        }
        assertEquals("SETS_ALREADY_RECORDED", error.code)
        val result = controller.updatePlannedSets("w", "bench", mapOf("sets" to 2, "expectedVersion" to 5), request)
        assertEquals(2, result["plannedSets"])
        assertEquals(1, result["recordedSets"])
        assertEquals(3, (original["exercises"] as List<*>).let { (it[0] as Map<*, *>)["sets"] })
    }

    @Test
    fun `stale version completed workout and malformed count are rejected`() {
        assertEquals("WORKOUT_VERSION_CONFLICT", assertThrows(ApiException::class.java) {
            controller.updatePlannedSets("w", "bench", mapOf("sets" to 2, "expectedVersion" to 4), request)
        }.code)
        for (invalid in listOf(-1, 1001, 1.5, "3")) {
            assertEquals("VALIDATION_ERROR", assertThrows(ApiException::class.java) {
                controller.updatePlannedSets("w", "bench", mapOf("sets" to invalid, "expectedVersion" to 5), request)
            }.code)
        }
        payload["status"] = "COMPLETED"
        assertEquals("INVALID_STATE", assertThrows(ApiException::class.java) {
            controller.advanceExercise("w", mapOf("completedExerciseId" to "bench"), request)
        }.code)
        assertEquals("INVALID_STATE", assertThrows(ApiException::class.java) {
            controller.updatePlannedSets("w", "bench", mapOf("sets" to 2, "expectedVersion" to 5), request)
        }.code)
    }
}
