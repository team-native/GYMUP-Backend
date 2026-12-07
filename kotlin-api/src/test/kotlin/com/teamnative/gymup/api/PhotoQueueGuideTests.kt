package com.teamnative.gymup.api

import com.fasterxml.jackson.databind.ObjectMapper
import com.teamnative.gymup.core.ExerciseGuides
import com.teamnative.gymup.core.JwtAuthenticationInterceptor
import com.teamnative.gymup.db.DomainRecord
import com.teamnative.gymup.db.DomainStore
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.mock.web.MockHttpServletRequest
import java.time.Instant

class PhotoQueueGuideTests {
    private val store = Mockito.mock(DomainStore::class.java)
    private val request = MockHttpServletRequest().apply { setAttribute(JwtAuthenticationInterceptor.USER_ID_ATTRIBUTE, "owner") }

    @Test
    fun `filter then stamp are both accepted without blocking on an existing job`() {
        val photo = DomainRecord("p", "owner", mutableMapOf("status" to "READY"), Instant.now(), Instant.now())
        Mockito.`when`(store.get("owner", "photo", "p")).thenReturn(photo)
        val controller = PhotoController(store, "test-secret", "https://example.test", "/tmp")
        assertEquals("PROCESSING", controller.applyFilter("p", mapOf("preset" to "Mirror"), request)["status"])
        assertEquals("PROCESSING", controller.applyStamp("p", mapOf("layoutId" to "default"), request)["status"])
        assertEquals("PROCESSING", controller.editPhoto("p", mapOf("filter" to mapOf("preset" to "Natural"), "stamp" to mapOf("layoutId" to "default")), request)["status"])
        Mockito.verify(store, Mockito.never()).list("owner", "photo_job")
        assertEquals("INVALID_FILTER", assertThrows(ApiException::class.java) {
            controller.editPhoto("p", mapOf("filter" to mapOf("preset" to "unknown"), "stamp" to mapOf("layoutId" to "default")), request)
        }.code)
    }

    @Test
    fun `all supported IDs have guides and availability agrees with lookup`() {
        val guides = ExerciseGuides(ObjectMapper())
        Mockito.`when`(store.list("owner", "workout")).thenReturn(emptyList())
        val controller = GuideAndToolsController(store, guides)
        for (id in listOf("bench", "bench-press", "incline", "fly", "pushdown", "shoulder", "deadlift", "squat", "leg-press", "leg-curl", "plank")) {
            val guide = controller.exerciseGuide(id, request)
            assertEquals(id, guide["exerciseId"])
            assertTrue((guide["keyPoints"] as List<*>).isNotEmpty())
            assertTrue((guide["commonMistakes"] as List<*>).isNotEmpty())
            assertEquals(true, controller.firstTimeStatus(id, request)["guideAvailable"])
        }
        assertEquals(false, controller.firstTimeStatus("custom-unregistered", request)["guideAvailable"])
        assertEquals("GUIDE_NOT_FOUND", assertThrows(ApiException::class.java) {
            controller.exerciseGuide("custom-unregistered", request)
        }.code)
    }
}
