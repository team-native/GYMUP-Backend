package com.teamnative.gymup.core

import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.ObjectMapper
import org.springframework.beans.factory.annotation.Value
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path

@Component
class ExerciseGuides(
    mapper: ObjectMapper,
    @Value("\${gymup.guide-media-root:/srv/gymup/guide-media}") private val mediaRoot: String = "/srv/gymup/guide-media",
    @Value("\${gymup.public-base-url:http://localhost:8001}") private val publicBaseUrl: String = "http://localhost:8001",
) {
    private val guides: Map<String, Map<String, Any?>> = ClassPathResource("exercise-guides.json").inputStream.use {
        mapper.readValue(it, object : TypeReference<List<Map<String, Any?>>>() {})
            .associateBy { row -> row["exerciseId"].toString() }
    }
    fun find(exerciseId: String): Map<String, Any?>? {
        val guide = guides[exerciseId] ?: return null
        val mediaId = if (exerciseId == "bench-press") "bench" else exerciseId
        val video = Path.of(mediaRoot).resolve("$mediaId.mp4")
        return if (Files.isRegularFile(video) && Files.size(video) > 0) {
            guide + mapOf("mediaUrl" to "${publicBaseUrl.trimEnd('/')}/media/guides/$mediaId.mp4", "mediaType" to "video/mp4", "mediaAttribution" to "GYMUP")
        } else guide
    }
}
