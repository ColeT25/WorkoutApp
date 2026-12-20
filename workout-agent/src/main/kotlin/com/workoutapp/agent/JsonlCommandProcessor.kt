package com.workoutapp.agent

import com.workoutapp.core.DEFAULT_DURATION_SECONDS
import com.workoutapp.core.ExerciseOutcome
import com.workoutapp.core.ExerciseTargetType
import com.workoutapp.core.MovementRung
import com.workoutapp.core.Progression
import com.workoutapp.core.ProgramImportPreview
import com.workoutapp.core.ProgramJson
import com.workoutapp.core.TargetSide
import com.workoutapp.core.WorkoutApplication
import com.workoutapp.core.WorkoutException
import java.time.DayOfWeek
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

class JsonlCommandProcessor(
    private val application: WorkoutApplication,
) {
    private val movementJson = Json { encodeDefaults = true }

    fun execute(command: JsonObject): JsonObject {
        val operation = command.requiredString("op")
        val result = when (operation) {
            "create_exercise" -> application.createExercise(
                name = command.requiredString("name"),
                setCount = command.requiredInt("sets"),
                repCount = command.repCount(),
                currentWeightLb = command.requiredDouble("weightLb"),
                increaseLb = command.requiredDouble("increaseLb"),
                decreaseLb = command.requiredDouble("decreaseLb"),
                targetType = command.targetType(),
                durationSeconds = command.durationSeconds(),
                maxRepCount = command.optionalInt("maxReps"),
                targetSide = command.targetSide(),
                progression = command["progression"]?.let(ProgramJson::decodeProgression),
            ).toJson()
            "update_exercise" -> application.updateExercise(
                id = command.requiredString("id"),
                name = command.requiredString("name"),
                setCount = command.requiredInt("sets"),
                repCount = command.repCount(),
                currentWeightLb = command.requiredDouble("weightLb"),
                increaseLb = command.requiredDouble("increaseLb"),
                decreaseLb = command.requiredDouble("decreaseLb"),
                targetType = command.targetType(),
                durationSeconds = command.durationSeconds(),
                maxRepCount = command.optionalInt("maxReps"),
                targetSide = command.targetSide(),
                progression = command["progression"]?.let(ProgramJson::decodeProgression),
                replaceProgression = "progression" in command,
            ).toJson()
            "set_movement_ladder" -> application.setMovementLadder(
                id = command.requiredString("id"),
                rungs = command.requiredArray("rungs").map { movementJson.decodeFromJsonElement(MovementRung.serializer(), it) },
            ).toJson()
            "select_easier_movement" -> application.selectEasierMovement(
                id = command.requiredString("id"),
                rung = command.requiredInt("rung"),
            ).toJson()
            "select_easier_session_movement" -> application.selectEasierSessionMovement(
                sessionId = command.requiredString("sessionId"),
                sessionExerciseId = command.requiredString("sessionExerciseId"),
                rung = command.requiredInt("rung"),
            ).toJson()
            "archive_exercise" -> application.archiveExercise(command.requiredString("id")).toJson()
            "list_exercises" -> buildJsonArray { application.listExercises(command.boolean("includeArchived")).forEach { add(it.toJson()) } }
            "create_workout" -> application.createWorkout(command.requiredString("name")).toJson()
            "update_workout" -> application.updateWorkout(command.requiredString("id"), command.requiredString("name")).toJson()
            "archive_workout" -> application.archiveWorkout(command.requiredString("id")).toJson()
            "list_workouts" -> buildJsonArray { application.listWorkouts(command.boolean("includeArchived")).forEach { add(it.toJson()) } }
            "add_exercise" -> application.addExerciseToWorkout(command.requiredString("workoutId"), command.requiredString("exerciseId")).toJson()
            "remove_exercise" -> application.removeExerciseFromWorkout(command.requiredString("workoutId"), command.requiredString("exerciseId")).toJson()
            "reorder_exercises" -> application.reorderWorkoutExercises(
                command.requiredString("workoutId"),
                command.requiredArray("exerciseIds").map { it.jsonPrimitive.content },
            ).toJson()
            "schedule_workout" -> application.assignWorkoutToDays(
                command.requiredString("workoutId"),
                command.requiredArray("days").map { day -> day.jsonPrimitive.content.toDayOfWeek() }.toSet(),
            ).toJson()
            "today" -> buildJsonArray { application.getTodayWorkouts(command.requiredString("day").toDayOfWeek()).forEach { add(it.toJson()) } }
            "start_session" -> application.startSession(
                workoutId = command.requiredString("workoutId"),
                localDate = command.requiredString("date"),
                substitutions = command.substitutions(),
                additionalExerciseIds = command.optionalArray("additionalExerciseIds")?.map { it.jsonPrimitive.content } ?: emptyList(),
            ).toJson()
            "get_session" -> application.getSession(command.requiredString("sessionId"))?.toJson() ?: error("Session not found")
            "mark_exercise" -> application.recordExerciseOutcome(
                sessionId = command.requiredString("sessionId"),
                plannedExerciseId = command.requiredString("plannedExerciseId"),
                outcome = ExerciseOutcome.valueOf(command.requiredString("outcome").uppercase()),
                note = command.optionalString("note") ?: "",
                upperRepTargetReached = command.optionalBoolean("upperRepTargetReached"),
            ).toJson()
            "add_session_exercise" -> application.addExerciseToSession(
                sessionId = command.requiredString("sessionId"),
                exerciseId = command.requiredString("exerciseId"),
            ).toJson()
            "remove_session_exercise" -> application.removeExerciseFromSession(
                sessionId = command.requiredString("sessionId"),
                sessionExerciseId = command.requiredString("sessionExerciseId"),
            ).toJson()
            "set_session_note" -> application.setSessionNote(command.requiredString("sessionId"), command.optionalString("note") ?: "").toJson()
            "finish_session" -> application.finishSession(
                sessionId = command.requiredString("sessionId"),
                note = command.optionalString("note"),
                advanceMovementEntryIds = command.optionalArray("advanceMovementEntryIds")
                    ?.map { it.jsonPrimitive.content }?.toSet().orEmpty(),
            ).toJson()
            "cancel_session" -> application.cancelSession(command.requiredString("sessionId")).toJson()
            "export_program" -> ProgramJson.toJson(application.programs.exportProgram())
            "preview_program", "import_program" -> {
                val program = ProgramJson.fromJson(command["program"]
                    ?: throw WorkoutException("invalid_program", "A program object is required"))
                val actions = command["exerciseActions"]?.let(ProgramJson::decodeActions).orEmpty()
                val preview = if (operation == "preview_program") {
                    application.programs.preview(program, actions)
                } else {
                    application.programs.importProgram(program, actions, command.boolean("allowScheduleOverlap"))
                }
                preview.toJson()
            }
            "history" -> buildJsonArray { application.history().forEach { add(it.toJson()) } }
            "state" -> buildJsonObject {
                putJsonArray("exercises") { application.listExercises(includeArchived = true).forEach { add(it.toJson()) } }
                putJsonArray("workouts") { application.listWorkouts(includeArchived = true).forEach { add(it.toJson()) } }
                putJsonArray("sessions") { application.history().forEach { add(it.toJson()) } }
                application.activeSession()?.let { put("activeSession", it.toJson()) }
            }
            else -> error("Unknown operation: $operation")
        }
        return buildJsonObject {
            put("ok", true)
            put("op", operation)
            put("result", result)
        }
    }

    private fun ProgramImportPreview.toJson(): JsonObject = buildJsonObject {
        put("newExerciseCount", newExerciseCount)
        put("reusedExerciseCount", reusedExerciseCount)
        put("workoutCount", workoutCount)
        putJsonArray("exercises") {
            exercises.forEach { exercise ->
                add(buildJsonObject {
                    put("key", exercise.key)
                    put("skipped", exercise.skipped)
                    exercise.nameMatch?.let { put("nameMatch", it.toJson()) }
                    exercise.reusedExercise?.let { put("reusedExercise", it.toJson()) }
                    putJsonArray("differences") {
                        exercise.differences.forEach { difference ->
                            add(buildJsonObject {
                                put("field", difference.field)
                                put("incoming", difference.incoming)
                                put("existing", difference.existing)
                            })
                        }
                    }
                })
            }
        }
        putJsonArray("problems") {
            problems.forEach { problem ->
                add(buildJsonObject {
                    put("code", problem.code)
                    put("message", problem.message)
                })
            }
        }
        putJsonArray("scheduleOverlaps") {
            scheduleOverlaps.forEach { overlap ->
                add(buildJsonObject {
                    put("day", overlap.day.name)
                    put("existingWorkouts", JsonArray(overlap.existingWorkouts.map(::JsonPrimitive)))
                    put("incomingWorkouts", JsonArray(overlap.incomingWorkouts.map(::JsonPrimitive)))
                })
            }
        }
    }

    private fun ExerciseOutcome.toJson(): JsonPrimitive = JsonPrimitive(name)

    private fun com.workoutapp.core.Exercise.toJson() = buildJsonObject {
        put("id", id)
        put("name", name)
        put("sets", setCount)
        put("reps", repCount)
        maxRepCount?.let { put("maxReps", it) }
        put("targetSide", targetSide.name)
        put("targetType", targetType.name)
        put("seconds", durationSeconds)
        put("weightLb", currentWeightLb)
        put("increaseLb", increaseLb)
        put("decreaseLb", decreaseLb)
        put("archived", archived)
        progression?.let { put("progression", movementJson.encodeToJsonElement(Progression.serializer(), it)) }
        movementLadder?.let { put("movementLadder", movementJson.encodeToJsonElement(com.workoutapp.core.MovementLadder.serializer(), it)) }
    }

    private fun com.workoutapp.core.Workout.toJson() = buildJsonObject {
        put("id", id)
        put("name", name)
        put("archived", archived)
        putJsonArray("exerciseIds") { exercises.sortedBy { it.position }.forEach { add(JsonPrimitive(it.exerciseId)) } }
        putJsonArray("days") { scheduledDays.sortedBy(DayOfWeek::getValue).forEach { add(JsonPrimitive(it.name)) } }
    }

    private fun com.workoutapp.core.WorkoutSession.toJson() = buildJsonObject {
        put("id", id)
        put("workoutId", workoutId)
        put("workoutName", workoutName)
        put("date", localDate)
        put("startedAt", startedAt)
        put("completedAt", completedAt)
        put("status", status.name)
        put("note", note)
        putJsonArray("exercises") { exercises.sortedBy { it.position }.forEach { entry ->
            add(buildJsonObject {
                put("id", entry.id)
                put("plannedExerciseId", entry.plannedExerciseId)
                put("plannedExerciseName", entry.plannedExerciseName)
                put("plannedSets", entry.plannedSetCount)
                put("plannedReps", entry.plannedRepCount)
                entry.plannedMaxRepCount?.let { put("plannedMaxReps", it) }
                put("plannedTargetSide", entry.plannedTargetSide.name)
                put("plannedTargetType", entry.plannedTargetType.name)
                put("plannedSeconds", entry.plannedDurationSeconds)
                put("plannedWeightLb", entry.plannedWeightLb)
                put("performedExerciseId", entry.performedExerciseId)
                put("performedExerciseName", entry.performedExerciseName)
                put("performedSets", entry.performedSetCount)
                put("performedReps", entry.performedRepCount)
                entry.performedMaxRepCount?.let { put("performedMaxReps", it) }
                put("performedTargetSide", entry.performedTargetSide.name)
                put("performedTargetType", entry.performedTargetType.name)
                put("performedSeconds", entry.performedDurationSeconds)
                put("performedWeightLb", entry.performedWeightLb)
                put("performedIncreaseLb", entry.performedIncreaseLb)
                put("performedDecreaseLb", entry.performedDecreaseLb)
                entry.performedProgression?.let {
                    put("performedProgression", movementJson.encodeToJsonElement(Progression.serializer(), it))
                }
                put("outcome", entry.outcome?.name)
                entry.upperRepTargetReached?.let { put("upperRepTargetReached", it) }
                put("note", entry.note)
                put("isAdHoc", entry.isAdHoc)
                entry.performedMovementLevel?.let { level ->
                    put("performedMovementLevel", movementJson.encodeToJsonElement(com.workoutapp.core.MovementLevel.serializer(), level))
                    put("movementAdvancementCriteria", level.advancementCriteria())
                    put("canAdvanceMovement", status == com.workoutapp.core.SessionStatus.ACTIVE && entry.canAdvanceMovement())
                }
            })
        } }
    }

    private fun JsonObject.requiredString(name: String): String = optionalString(name)
        ?: error("$name is required")

    private fun JsonObject.optionalString(name: String): String? = get(name)?.jsonPrimitive?.contentOrNull

    private fun JsonObject.requiredInt(name: String): Int = get(name)?.jsonPrimitive?.int
        ?: error("$name is required")

    private fun JsonObject.requiredDouble(name: String): Double = get(name)?.jsonPrimitive?.double
        ?: error("$name is required")

    private fun JsonObject.targetType(): ExerciseTargetType = optionalString("targetType")
        ?.let { ExerciseTargetType.valueOf(it.uppercase()) }
        ?: ExerciseTargetType.REPS

    private fun JsonObject.repCount(): Int =
        if (targetType() == ExerciseTargetType.TIME) optionalInt("reps") ?: 1 else requiredInt("reps")

    private fun JsonObject.targetSide(): TargetSide {
        val value = optionalString("targetSide") ?: return TargetSide.BILATERAL
        return TargetSide.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
            ?: throw WorkoutException("invalid_exercise", "targetSide must be BILATERAL or PER_SIDE")
    }

    private fun JsonObject.durationSeconds(): Int = optionalInt("seconds")
        ?: optionalInt("durationSeconds")
        ?: DEFAULT_DURATION_SECONDS

    private fun JsonObject.optionalInt(name: String): Int? = get(name)?.jsonPrimitive?.int

    private fun JsonObject.optionalBoolean(name: String): Boolean? = get(name)?.let {
        (it as? JsonPrimitive)?.takeUnless { value -> value.isString }?.booleanOrNull
            ?: throw WorkoutException("invalid_exercise_outcome", "$name must be a JSON boolean")
    }

    private fun JsonObject.boolean(name: String): Boolean = get(name)?.jsonPrimitive?.booleanOrNull ?: false

    private fun JsonObject.requiredArray(name: String): JsonArray = get(name)?.jsonArray
        ?: error("$name is required")

    private fun JsonObject.optionalArray(name: String): JsonArray? = get(name)?.jsonArray

    private fun JsonObject.substitutions(): Map<String, String> = get("substitutions")?.jsonObject
        ?.mapValues { (_, value) -> value.jsonPrimitive.content }
        ?: emptyMap()

    private fun String.toDayOfWeek(): DayOfWeek = toIntOrNull()?.let(DayOfWeek::of)
        ?: DayOfWeek.valueOf(uppercase())
}
