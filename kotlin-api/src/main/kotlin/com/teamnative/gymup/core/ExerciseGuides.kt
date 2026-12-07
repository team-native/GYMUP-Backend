package com.teamnative.gymup.core

import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.ObjectMapper
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Component

@Component
class ExerciseGuides(mapper: ObjectMapper) {
    private val guides: Map<String, Map<String, Any?>> = ClassPathResource("exercise-guides.json").inputStream.use {
        mapper.readValue(it, object : TypeReference<List<Map<String, Any?>>>() {})
            .associateBy { row -> row["exerciseId"].toString() }
    }
    fun find(exerciseId: String): Map<String, Any?>? = guides[exerciseId]
}
