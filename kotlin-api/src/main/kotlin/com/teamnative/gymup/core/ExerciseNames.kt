package com.teamnative.gymup.core

/** Shared display labels for legacy iOS exercise IDs that were saved without names. */
object ExerciseNames {
    private val legacyNames = mapOf(
        "bench-press" to "벤치프레스",
        "bench" to "벤치프레스",
        "squat" to "스쿼트",
        "deadlift" to "데드리프트",
        "leg-press" to "레그프레스",
        "leg-curl" to "레그컬",
        "plank" to "플랭크",
        "pushdown" to "푸시다운",
        "fly" to "플라이",
        "incline" to "인클라인 프레스",
        "shoulder" to "숄더 프레스",
    )

    fun resolve(exercise: Map<String, Any?>): String {
        for (key in listOf("name", "exerciseName")) {
            val value = (exercise[key] as? String)?.trim()
            if (!value.isNullOrEmpty() && value != "Exercise") return value
        }
        val id = exercise["exerciseId"]?.toString().orEmpty()
        return legacyNames[id] ?: id
    }
}
