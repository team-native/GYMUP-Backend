package com.teamnative.gymup.api

import com.teamnative.gymup.core.ExerciseNames
import com.teamnative.gymup.core.JwtAuthenticationInterceptor
import com.teamnative.gymup.db.DomainRecord
import com.teamnative.gymup.db.DomainStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.mock.web.MockHttpServletRequest
import java.time.Instant

class NextSetNameTests {
    @Test
    fun `explicit name alias and legacy id resolve correctly`() {
        assertEquals("사용자 운동", ExerciseNames.resolve(mapOf("exerciseId" to "bench", "name" to "사용자 운동")))
        assertEquals("벤치프레스", ExerciseNames.resolve(mapOf("exerciseId" to "bench-press")))
        assertEquals("케이블 플라이", ExerciseNames.resolve(mapOf("exerciseId" to "fly", "name" to "  ", "exerciseName" to "케이블 플라이")))
        assertEquals("custom-id", ExerciseNames.resolve(mapOf("exerciseId" to "custom-id")))
    }

    @Test
    fun `existing workout snapshot without name returns legacy exercise label`() {
        val store = Mockito.mock(DomainStore::class.java)
        val workout = DomainRecord("workout", "owner", mutableMapOf(
            "routine" to mapOf("exercises" to listOf(mapOf("exerciseId" to "bench-press", "sets" to 3, "reps" to 10, "weight" to 50))),
            "currentExerciseIndex" to 0,
            "sets" to emptyList<Any>(),
        ), Instant.now(), Instant.now())
        Mockito.`when`(store.get("owner", "workout", "workout")).thenReturn(workout)
        val request = MockHttpServletRequest().apply { setAttribute(JwtAuthenticationInterceptor.USER_ID_ATTRIBUTE, "owner") }
        val next = WorkoutController(store).nextSet("workout", request)
        assertEquals("벤치프레스", next["exerciseName"])
        assertEquals(1, next["setIndex"])
    }
}
