package com.teamnative.gymup.api

import com.teamnative.gymup.core.ExerciseNames
import com.teamnative.gymup.core.JwtAuthenticationInterceptor
import com.teamnative.gymup.db.DomainRecord
import com.teamnative.gymup.db.DomainStore
import jakarta.servlet.http.HttpServletRequest
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.Duration
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID
import kotlin.math.max

@RestController
@RequestMapping("/api/v1")
class WorkoutController(
    private val domainStore: DomainStore,
) {
    @PostMapping("/workouts")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    fun startWorkout(
        @RequestBody body: Map<String, Any?>,
        request: HttpServletRequest,
    ): Map<String, Any?> {
        val userId = userId(request)
        required(body, "routineId")
        val routineId = body["routineId"].toString()
        val routine = domainStore.get(userId, "routine", routineId)
            ?: throw ApiException(HttpStatus.NOT_FOUND, "ROUTINE_NOT_FOUND", "Routine not found")
        if (domainStore.list(userId, "workout").any { it.payload["status"] == "IN_PROGRESS" }) {
            throw ApiException(HttpStatus.CONFLICT, "ACTIVE_WORKOUT_EXISTS", "An active workout already exists")
        }

        val snapshot = routine.payload.toMap()
        val workoutId = UUID.randomUUID().toString()
        val startedAt = body["startedAt"]?.toString() ?: nowIso()
        val payload = mutableMapOf<String, Any?>(
            "workoutId" to workoutId,
            "routineId" to routine.id,
            "routine" to snapshot,
            "routineName" to snapshot["name"],
            "status" to "IN_PROGRESS",
            "startedAt" to startedAt,
            "timezone" to (body["timezone"]?.toString() ?: "UTC"),
            "currentExerciseIndex" to 0,
            "sets" to emptyList<Map<String, Any?>>(),
            "prs" to emptyList<Map<String, Any?>>(),
        )
        domainStore.save(userId, "workout", payload, workoutId)
        return mapOf(
            "workoutId" to workoutId,
            "status" to "IN_PROGRESS",
            "routineSnapshot" to snapshot,
            "currentExercise" to snapshot.objectList("exercises").firstOrNull(),
            "startedAt" to startedAt,
            "version" to payload["version"],
        )
    }

    @GetMapping("/workouts/active")
    fun activeWorkout(request: HttpServletRequest): Map<String, Any?> {
        val activeWorkout = domainStore.list(userId(request), "workout")
            .firstOrNull { it.payload["status"] == "IN_PROGRESS" }
            ?: throw ApiException(HttpStatus.NOT_FOUND, "ACTIVE_WORKOUT_NOT_FOUND", "Active workout not found")
        val payload = activeWorkout.payload
        return mapOf(
            "workoutId" to (payload["workoutId"] ?: activeWorkout.id),
            "status" to payload["status"],
            "routineSnapshot" to payload["routine"],
            "currentExerciseIndex" to payload.int("currentExerciseIndex"),
            "sets" to payload.objectList("sets"),
            "startedAt" to payload["startedAt"],
            "version" to payload.int("version", 1),
        )
    }

    @PostMapping("/workouts/{workoutId}/sets")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    fun recordSet(
        @PathVariable workoutId: String,
        @RequestBody body: Map<String, Any?>,
        request: HttpServletRequest,
    ): Map<String, Any?> {
        val userId = userId(request)
        val workout = ownedWorkout(userId, workoutId)
        val payload = workout.payload
        if (payload["status"] != "IN_PROGRESS") {
            throw ApiException(HttpStatus.CONFLICT, "INVALID_STATE", "Workout is not active")
        }
        required(body, "exerciseId", "setIndex")
        val duration = body["durationSeconds"]?.let {
            val value = (it as? Number)?.toDouble()
            if (value == null || !value.isFinite() || value % 1.0 != 0.0 || value !in 1.0..86400.0) {
                throw ApiException(HttpStatus.BAD_REQUEST, "INVALID_SET", "durationSeconds must be an integer between 1 and 86400")
            }
            value.toInt()
        }
        if (duration == null) required(body, "weight", "reps")
        val exercises = payload.objectList("routine", "exercises")
        val index = payload.int("currentExerciseIndex")
        if (index !in exercises.indices) {
            throw ApiException(HttpStatus.BAD_REQUEST, "INVALID_SET", "There is no current exercise")
        }
        val planned = exercises[index]
        val exerciseId = body["exerciseId"].toString()
        if (exerciseId != planned["exerciseId"].toString()) {
            throw ApiException(HttpStatus.BAD_REQUEST, "INVALID_SET", "exerciseId is not the current exercise")
        }
        checkVersion(payload, body, required = false)
        val setIndex = boundedInteger(body, "setIndex", 1, 1000)
        val sets = payload.objectList("sets")
        if (sets.any { it["exerciseId"].toString() == exerciseId && it.int("setIndex") == setIndex }) {
            throw ApiException(HttpStatus.CONFLICT, "DUPLICATE_SET", "This set has already been recorded")
        }
        val weight = if (duration != null && body["weight"] == null) 0.0 else body.double("weight")
        val reps = body.int("reps")
        if (!weight.isFinite() || weight < 0 || reps < 0 || (duration == null && reps < 1)) {
            throw ApiException(HttpStatus.BAD_REQUEST, "INVALID_SET", "weight must be non-negative and reps must be positive")
        }

        val previous = previousRecord(userId, exerciseId)
        val isPr = duration == null && (previous == null || weight * reps > previous.double("weight") * previous.int("reps"))
        val item = mapOf(
            "setId" to UUID.randomUUID().toString(),
            "durationSeconds" to duration,
            "exerciseId" to exerciseId,
            "exerciseName" to ExerciseNames.resolve(planned),
            "setIndex" to setIndex,
            "weight" to weight,
            "reps" to reps,
            "completedAt" to (body["completedAt"]?.toString() ?: nowIso()),
            "pr" to isPr,
        )
        val updatedSets = sets + item
        val prs = payload.objectList("prs") + if (isPr) {
            listOf(mapOf("exerciseId" to exerciseId, "weight" to weight, "reps" to reps))
        } else {
            emptyList()
        }
        payload["sets"] = updatedSets
        payload["prs"] = prs
        val plannedSets = max(planned.int("sets"), setIndex)
        if (plannedSets != planned.int("sets")) updatePlan(payload, exercises, index, plannedSets)
        domainStore.save(userId, "workout", payload, workoutId)

        val action = if (setIndex < plannedSets) "REST" else "NEXT_EXERCISE"
        return item + mapOf(
            "workoutId" to workoutId,
            "plannedSets" to plannedSets,
            "nextAction" to action,
            "rest" to if (action == "REST") mapOf("durationSeconds" to planned.int("restSeconds", 90)) else null,
            "version" to payload["version"],
        )
    }

    @GetMapping("/exercises/{exerciseId}/previous-record")
    fun previousRecord(
        @PathVariable exerciseId: String,
        request: HttpServletRequest,
        @RequestParam(required = false) beforeWorkoutId: String?,
    ): Map<String, Any?> {
        val owner = userId(request)
        val cutoff = beforeWorkoutId?.let { ownedWorkout(owner, it).createdAt }
        val session = domainStore.list(owner, "workout")
            .filter { it.payload["status"] == "COMPLETED" && (cutoff == null || it.createdAt < cutoff) }
            .filter { it.payload.objectList("sets").any { set -> set["exerciseId"].toString() == exerciseId } }
            .maxWithOrNull(compareBy<DomainRecord> {
                parseDateTime((it.payload["endedAt"] ?: it.payload["completedAt"] ?: it.updatedAt.toString()).toString()).toInstant()
            }.thenBy { it.id })
            ?: return mapOf("exerciseId" to exerciseId, "hasPreviousRecord" to false, "sets" to emptyList<Any>())
        val sets = session.payload.objectList("sets")
            .filter { it["exerciseId"].toString() == exerciseId }
            .sortedBy { it.int("setIndex") }
        val record = sets.maxWithOrNull(compareBy<Map<String, Any?>> { it.double("weight") * it.int("reps") }.thenBy { it.int("setIndex") })!!
        return mapOf(
            "exerciseId" to exerciseId,
            "hasPreviousRecord" to true,
            "workoutId" to session.id,
            "weight" to record["weight"],
            "reps" to record["reps"],
            "setIndex" to record["setIndex"],
            "performedAt" to record["completedAt"],
            "sets" to sets.map { set -> mapOf(
                "setIndex" to set["setIndex"], "weight" to set["weight"], "reps" to set["reps"],
                "durationSeconds" to set["durationSeconds"],
            ) },
        )
    }

    @GetMapping("/workouts/{workoutId}/next-set")
    fun nextSet(@PathVariable workoutId: String, request: HttpServletRequest): Map<String, Any?> {
        val workout = domainStore.get(userId(request), "workout", workoutId)
            ?: throw ApiException(HttpStatus.NOT_FOUND, "WORKOUT_OR_NEXT_SET_NOT_FOUND", "Workout not found")
        val payload = workout.payload
        val exercises = payload.objectList("routine", "exercises")
        val index = payload.int("currentExerciseIndex")
        if (index !in exercises.indices) {
            throw ApiException(HttpStatus.NOT_FOUND, "WORKOUT_OR_NEXT_SET_NOT_FOUND", "No next set")
        }
        val exercise = exercises[index]
        val exerciseId = exercise["exerciseId"].toString()
        val completedIndex = payload.objectList("sets")
            .filter { it["exerciseId"].toString() == exerciseId }
            .maxOfOrNull { it.int("setIndex") } ?: 0
        return mapOf(
            "exerciseId" to exercise["exerciseId"],
            "exerciseName" to ExerciseNames.resolve(exercise),
            "setIndex" to completedIndex + 1,
            "plannedSets" to exercise.int("sets"),
            "version" to payload.int("version", 1),
            "weight" to (exercise["weight"] ?: 0),
            "reps" to (exercise["reps"] ?: 0),
            "restEndsAt" to null,
        )
    }

    @PatchMapping("/workouts/{workoutId}/current-exercise")
    @Transactional
    fun advanceExercise(
        @PathVariable workoutId: String,
        @RequestBody body: Map<String, Any?>,
        request: HttpServletRequest,
    ): Map<String, Any?> {
        val userId = userId(request)
        val workout = ownedWorkout(userId, workoutId)
        val payload = workout.payload
        if (payload["status"] != "IN_PROGRESS") {
            throw ApiException(HttpStatus.CONFLICT, "INVALID_STATE", "Workout is not active")
        }
        checkVersion(payload, body, required = false)
        val exercises = payload.objectList("routine", "exercises")
        val index = payload.int("currentExerciseIndex")
        if (index !in exercises.indices) {
            throw ApiException(HttpStatus.CONFLICT, "INVALID_STATE", "Workout has no current exercise")
        }
        val current = exercises[index]
        if (body["completedExerciseId"] != current["exerciseId"]) {
            throw ApiException(HttpStatus.CONFLICT, "INVALID_STATE", "completedExerciseId does not match current exercise")
        }
        val recorded = payload.objectList("sets").filter { it["exerciseId"].toString() == current["exerciseId"].toString() }
        val skipped = max(0, current.int("sets") - recorded.size)
        if (skipped > 0) {
            updatePlan(payload, exercises, index, recorded.maxOfOrNull { it.int("setIndex") } ?: 0)
        }

        payload["currentExerciseIndex"] = index + 1
        val next = exercises.getOrNull(index + 1)
        domainStore.save(userId, "workout", payload, workoutId)
        return mapOf(
            "workoutId" to workoutId,
            "skippedSets" to skipped,
            "currentExercise" to next,
            "nextExercise" to next,
            "status" to if (next == null) "READY_TO_COMPLETE" else "IN_PROGRESS",
            "version" to payload["version"],
        )
    }

    @PatchMapping("/workouts/{workoutId}/exercises/{exerciseId}/sets")
    @Transactional
    fun updatePlannedSets(
        @PathVariable workoutId: String,
        @PathVariable exerciseId: String,
        @RequestBody body: Map<String, Any?>,
        request: HttpServletRequest,
    ): Map<String, Any?> {
        val userId = userId(request)
        val payload = ownedWorkout(userId, workoutId).payload
        if (payload["status"] != "IN_PROGRESS") {
            throw ApiException(HttpStatus.CONFLICT, "INVALID_STATE", "Workout is not active")
        }
        checkVersion(payload, body, required = true)
        val count = boundedInteger(body, "sets", 0, 1000)
        val exercises = payload.objectList("routine", "exercises")
        val index = exercises.indexOfFirst { it["exerciseId"].toString() == exerciseId }
        if (index < 0) throw ApiException(HttpStatus.NOT_FOUND, "EXERCISE_NOT_FOUND", "Exercise is not in this workout")
        val recorded = payload.objectList("sets").filter { it["exerciseId"].toString() == exerciseId }
        if (count < (recorded.maxOfOrNull { it.int("setIndex") } ?: 0)) {
            throw ApiException(HttpStatus.CONFLICT, "SETS_ALREADY_RECORDED", "Cannot reduce below the highest recorded set index")
        }
        updatePlan(payload, exercises, index, count)
        domainStore.save(userId, "workout", payload, workoutId)
        return mapOf(
            "workoutId" to workoutId,
            "exerciseId" to exerciseId,
            "plannedSets" to count,
            "recordedSets" to recorded.size,
            "version" to payload["version"],
        )
    }

    @PostMapping("/workouts/{workoutId}/complete")
    @Transactional
    fun completeWorkout(
        @PathVariable workoutId: String,
        @RequestBody body: Map<String, Any?>,
        request: HttpServletRequest,
    ): Map<String, Any?> {
        val userId = userId(request)
        val workout = ownedWorkout(userId, workoutId)
        val payload = workout.payload
        if (payload["status"] == "COMPLETED") return completion(payload)
        if (!body.containsKey("expectedVersion")) {
            throw ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "expectedVersion is required")
        }
        if (body.int("expectedVersion") != payload.int("version", 1)) {
            throw ApiException(HttpStatus.CONFLICT, "WORKOUT_VERSION_CONFLICT", "Workout changed; reload its latest version")
        }
        val sets = payload.objectList("sets")

        val endedAt = body["endedAt"]?.toString()?.let(::parseDateTime) ?: OffsetDateTime.now(ZoneOffset.UTC)
        val startedAt = parseDateTime(payload["startedAt"].toString())
        val xp = if (sets.isEmpty()) 0 else sets.size * 10 + 50
        val growthDelta = if (sets.isEmpty()) 0 else 10
        payload.putAll(
            mapOf(
                "status" to "COMPLETED",
                "endedAt" to endedAt.toString(),
                "duration" to max(0, Duration.between(startedAt, endedAt).seconds).toInt(),
                "totalSets" to sets.size,
                "volume" to volume(payload),
                "xp" to xp,
                "growthDelta" to growthDelta,
                "completedAt" to endedAt.toString(),
            ),
        )
        domainStore.save(userId, "workout", payload, workoutId)
        domainStore.save(
            userId,
            "reward",
            mutableMapOf("workoutId" to workoutId, "xp" to xp, "growthDelta" to growthDelta, "bonuses" to emptyList<Any>(), "grantedAt" to endedAt.toString()),
            workoutId,
        )
        return completion(payload)
    }

    @GetMapping("/workouts/{workoutId}/summary")
    fun workoutSummary(@PathVariable workoutId: String, request: HttpServletRequest): Map<String, Any?> {
        val userId = userId(request)
        val workout = domainStore.get(userId, "workout", workoutId)
        if (workout == null || workout.payload["status"] != "COMPLETED") {
            throw ApiException(HttpStatus.NOT_FOUND, "SUMMARY_NOT_FOUND", "Completed workout summary not found")
        }
        val payload = workout.payload
        return mapOf(
            "duration" to payload["duration"],
            "totalSets" to payload["totalSets"],
            "volume" to payload["volume"],
            "prs" to payload["prs"],
            "growthDelta" to payload["growthDelta"],
            "xp" to payload["xp"],
            "levelUp" to false,
            "avatarGrowth" to growthValue(userId),
            "progressShotAvailable" to true,
        )
    }

    @GetMapping("/workouts/{workoutId}")
    fun workoutDetail(@PathVariable workoutId: String, request: HttpServletRequest): Map<String, Any?> {
        val workout = ownedWorkout(userId(request), workoutId)
        val payload = workout.payload
        val sets = payload.objectList("sets")
        val exercises = payload.objectList("routine", "exercises").map { exercise ->
            val exerciseId = exercise["exerciseId"].toString()
            mapOf(
                "exerciseId" to exercise["exerciseId"],
                "name" to ExerciseNames.resolve(exercise),
                "sets" to sets.filter { it["exerciseId"].toString() == exerciseId },
            )
        }
        return mapOf(
            "workoutId" to workoutId,
            "routine" to payload["routineName"],
            "duration" to (payload["duration"] ?: 0),
            "totalSets" to sets.size,
            "volume" to volume(payload),
            "exercises" to exercises,
        )
    }

    @GetMapping("/workouts")
    fun workoutHistory(
        request: HttpServletRequest,
        @RequestParam(required = false) cursor: String?,
        @RequestParam(defaultValue = "20") size: Int,
        @RequestParam(name = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
        @RequestParam(required = false) routineId: String?,
    ): Map<String, Any?> {
        if (size !in 1..100) throw ApiException(HttpStatus.BAD_REQUEST, "INVALID_QUERY", "size must be between 1 and 100")
        val docs = domainStore.list(userId(request), "workout")
            .filter { it.payload["status"] == "COMPLETED" }
            .filter { routineId == null || it.payload["routineId"] == routineId }
            .filter { from == null || dateOf(it.payload["startedAt"]) >= from }
            .filter { to == null || dateOf(it.payload["startedAt"]) <= to }
        val offset = decodeCursor(cursor)
        val page = docs.drop(offset).take(size)
        return mapOf(
            "items" to page.map { doc ->
                mapOf(
                    "workoutId" to doc.id,
                    "date" to doc.payload["startedAt"],
                    "routineName" to doc.payload["routineName"],
                    "duration" to doc.payload["duration"],
                    "totalSets" to doc.payload["totalSets"],
                    "volume" to doc.payload["volume"],
                )
            },
            "nextCursor" to encodeCursor(offset, size, docs.size),
        )
    }

    @GetMapping("/statistics/exercises/{exerciseId}")
    fun exerciseStatistics(
        @PathVariable exerciseId: String,
        request: HttpServletRequest,
        @RequestParam(defaultValue = "volume") metric: String,
        @RequestParam(name = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
        @RequestParam(defaultValue = "week") interval: String,
    ): Map<String, Any?> {
        val points = mutableMapOf<String, Double>()
        domainStore.list(userId(request), "workout")
            .filter { it.payload["status"] == "COMPLETED" }
            .forEach { workout ->
                val day = dateOf(workout.payload["startedAt"])
                if ((from != null && day < from) || (to != null && day > to)) return@forEach
                val sets = workout.payload.objectList("sets").filter { it["exerciseId"].toString() == exerciseId }
                if (sets.isEmpty()) return@forEach
                val key = if (interval == "day") day.toString() else day.minusDays((day.dayOfWeek.value - 1).toLong()).toString()
                val value = when (metric) {
                    "volume" -> sets.sumOf { it.double("weight") * it.int("reps") }
                    "weight", "estimated1rm" -> sets.maxOf { it.double("weight") }
                    else -> sets.size.toDouble()
                }
                points[key] = (points[key] ?: 0.0) + value
            }
        val series = points.toSortedMap().map { (date, value) -> mapOf("date" to date, "value" to value) }
        val values = series.map { it["value"] as Double }
        return mapOf(
            "exerciseId" to exerciseId,
            "metric" to metric,
            "points" to series,
            "summary" to mapOf("latest" to values.lastOrNull(), "best" to values.maxOrNull()),
        )
    }

    fun growthValue(userId: String): Int = minOf(
        100,
        domainStore.list(userId, "workout").sumOf { workout ->
            val payload = workout.payload
            if (payload["status"] != "COMPLETED") {
                0
            } else {
                (payload["growthDelta"] as? Number)?.toInt()
                    ?: if (payload.objectList("sets").isNotEmpty()) 10 else 0
            }
        },
    )

    private fun previousRecord(userId: String, exerciseId: String): Map<String, Any?>? =
        domainStore.list(userId, "workout")
            .asSequence()
            .filter { it.payload["status"] == "COMPLETED" }
            .flatMap { it.payload.objectList("sets").asSequence() }
            .filter { it["exerciseId"].toString() == exerciseId }
            .maxByOrNull { it.double("weight") * it.int("reps") }

    private fun ownedWorkout(userId: String, workoutId: String): DomainRecord =
        domainStore.get(userId, "workout", workoutId)
            ?: throw ApiException(HttpStatus.NOT_FOUND, "WORKOUT_NOT_FOUND", "Workout not found")

    private fun completion(payload: Map<String, Any?>): Map<String, Any?> = mapOf(
        "workoutId" to payload["workoutId"],
        "status" to "COMPLETED",
        "duration" to (payload["duration"] ?: 0),
        "totalSets" to (payload["totalSets"] ?: payload.objectList("sets").size),
        "volume" to (payload["volume"] ?: volume(payload)),
        "prs" to (payload["prs"] ?: emptyList<Any>()),
        "xp" to (payload["xp"] ?: 0),
        "growthDelta" to (payload["growthDelta"] ?: 0),
        "version" to (payload["version"] ?: 1),
    )

    private fun volume(payload: Map<String, Any?>): Double =
        payload.objectList("sets").sumOf { it.double("weight") * it.int("reps") }

    private fun parseDateTime(value: String): OffsetDateTime = OffsetDateTime.parse(value)

    private fun dateOf(value: Any?): LocalDate = LocalDate.parse(value.toString().take(10))

    private fun nowIso(): String = OffsetDateTime.now(ZoneOffset.UTC).toString()

    private fun decodeCursor(cursor: String?): Int {
        if (cursor == null) return 0
        return try {
            max(0, String(Base64.getUrlDecoder().decode(cursor), Charsets.UTF_8).toInt())
        } catch (_: Exception) {
            throw ApiException(HttpStatus.BAD_REQUEST, "INVALID_QUERY", "cursor is invalid")
        }
    }

    private fun encodeCursor(offset: Int, size: Int, total: Int): String? =
        if (offset + size < total) Base64.getUrlEncoder().withoutPadding()
            .encodeToString((offset + size).toString().toByteArray(Charsets.UTF_8)) else null

    private fun boundedInteger(body: Map<String, Any?>, key: String, minimum: Int, maximum: Int): Int {
        val value = (body[key] as? Number)?.toDouble()
        if (value == null || !value.isFinite() || value % 1.0 != 0.0 || value < minimum || value > maximum) {
            throw ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "$key must be an integer between $minimum and $maximum")
        }
        return value.toInt()
    }

    private fun checkVersion(payload: Map<String, Any?>, body: Map<String, Any?>, required: Boolean) {
        if (!required && !body.containsKey("expectedVersion")) return
        val version = boundedInteger(body, "expectedVersion", 1, Int.MAX_VALUE)
        if (version != payload.int("version", 1)) {
            throw ApiException(HttpStatus.CONFLICT, "WORKOUT_VERSION_CONFLICT", "Workout changed; reload its latest version")
        }
    }

    private fun updatePlan(payload: MutableMap<String, Any?>, exercises: List<Map<String, Any?>>, index: Int, count: Int) {
        @Suppress("UNCHECKED_CAST")
        val snapshot = (payload["routine"] as Map<String, Any?>).toMutableMap()
        snapshot["exercises"] = exercises.mapIndexed { position, exercise ->
            if (position == index) exercise + mapOf("originalSets" to (exercise["originalSets"] ?: exercise["sets"]), "sets" to count)
            else exercise
        }
        payload["routine"] = snapshot
    }

    private fun userId(request: HttpServletRequest): String =
        request.getAttribute(JwtAuthenticationInterceptor.USER_ID_ATTRIBUTE) as? String
            ?: throw ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Bearer token is required")

    private fun required(body: Map<String, Any?>, vararg keys: String) {
        val missing = keys.filterNot(body::containsKey)
        if (missing.isNotEmpty()) {
            throw ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Required fields: ${missing.joinToString(", ")}")
        }
    }

    private fun Map<String, Any?>.int(key: String, default: Int = 0): Int =
        (this[key] as? Number)?.toInt() ?: this[key]?.toString()?.toIntOrNull() ?: default

    private fun Map<String, Any?>.double(key: String): Double =
        (this[key] as? Number)?.toDouble() ?: this[key]?.toString()?.toDoubleOrNull() ?: 0.0

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.objectList(vararg path: String): List<Map<String, Any?>> {
        val value = path.fold<String, Any?>(this) { current, key -> (current as? Map<*, *>)?.get(key) }
        return (value as? List<*>)?.mapNotNull { it as? Map<String, Any?> } ?: emptyList()
    }
}
