package com.teamnative.gymup.api

import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.ObjectMapper
import com.teamnative.gymup.core.ExerciseGuides
import com.teamnative.gymup.core.ExerciseNames
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.core.io.ClassPathResource
import java.nio.file.Files

class ExerciseCatalogTests {
    @Test
    fun `catalog has 93 app IDs plus legacy alias and all required guide content`() {
        val mapper = ObjectMapper()
        val rows = ClassPathResource("exercise-guides.json").inputStream.use {
            mapper.readValue(it, object : TypeReference<List<Map<String, Any?>>>() {})
        }
        assertEquals(94, rows.size)
        assertEquals(94, rows.map { it["exerciseId"] }.toSet().size)
        val guides = ExerciseGuides(mapper)
        for (row in rows) {
            val id = row["exerciseId"].toString()
            val guide = guides.find(id)!!
            for (key in listOf("targetMuscles", "keyPoints", "commonMistakes")) {
                assertTrue((guide[key] as List<*>).isNotEmpty(), "$id $key")
            }
            assertFalse(guide["safetyNotice"].toString().isBlank())
            assertEquals(row["name"], ExerciseNames.resolve(mapOf("exerciseId" to id)))
            assertNull(guide["mediaUrl"])
        }
        assertEquals("루마니안 데드리프트", guides.find("deadlift")!!["name"])
        assertEquals("인클라인 덤벨 프레스", guides.find("incline")!!["name"])
        assertEquals("케이블 플라이", guides.find("fly")!!["name"])
        assertNull(guides.find("../private"))
    }

    @Test
    fun `only published video files enable GYMUP media URL and alias uses canonical ID`() {
        val root = Files.createTempDirectory("guide-media")
        try {
            val guides = ExerciseGuides(ObjectMapper(), root.toString(), "https://example.test")
            assertNull(guides.find("bench")!!["mediaUrl"])
            Files.write(root.resolve("bench.mp4"), byteArrayOf(1))
            for (id in listOf("bench", "bench-press")) {
                assertEquals("https://example.test/media/guides/bench.mp4", guides.find(id)!!["mediaUrl"])
                assertEquals("GYMUP", guides.find(id)!!["mediaAttribution"])
            }
        } finally {
            Files.deleteIfExists(root.resolve("bench.mp4"))
            Files.deleteIfExists(root)
        }
    }
}
