package com.workoutapp.core

import java.time.DayOfWeek
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

const val PROGRAM_VERSION = 1

@Serializable
data class WorkoutProgram(
    val version: Int,
    val exercises: List<ProgramExercise>,
    val workouts: List<ProgramWorkout>,
)

@Serializable
data class ProgramExercise(
    val key: String,
    val name: String,
    val sets: Int,
    val target: ProgramTarget,
    val startingWeightLb: Double,
    val increaseLb: Double,
    val decreaseLb: Double,
    val movementLadder: ProgramMovementLadder? = null,
    val progression: Progression? = null,
) {
    internal fun toExercise(id: String) = Exercise(
        id = id,
        name = name.trim(),
        setCount = sets,
        repCount = when (target) {
            is ProgramTarget.Reps -> target.reps
            is ProgramTarget.RepRange -> target.minReps
            is ProgramTarget.Time -> 1
        },
        currentWeightLb = startingWeightLb,
        increaseLb = increaseLb,
        decreaseLb = decreaseLb,
        targetType = if (target is ProgramTarget.Time) ExerciseTargetType.TIME else ExerciseTargetType.REPS,
        durationSeconds = (target as? ProgramTarget.Time)?.seconds ?: DEFAULT_DURATION_SECONDS,
        maxRepCount = (target as? ProgramTarget.RepRange)?.maxReps,
        targetSide = target.side,
        progression = progression,
    )
}

@Serializable
data class ProgramMovementRung(val exerciseKey: String, val sets: Int, val target: ProgramTarget)

@Serializable
data class ProgramMovementLadder(val rungs: List<ProgramMovementRung>, val currentRung: Int = 0) {
    internal fun resolve(exerciseId: (String) -> String): MovementLadder = MovementLadder(
        rungs.map { MovementRung(exerciseId(it.exerciseKey), it.sets, it.target) },
        currentRung,
    )
}

@Serializable
sealed interface ProgramTarget {
    val side: TargetSide

    @Serializable
    @SerialName("reps")
    data class Reps(val reps: Int, override val side: TargetSide = TargetSide.BILATERAL) : ProgramTarget

    @Serializable
    @SerialName("rep_range")
    data class RepRange(
        val minReps: Int,
        val maxReps: Int,
        override val side: TargetSide = TargetSide.BILATERAL,
    ) : ProgramTarget

    @Serializable
    @SerialName("time")
    data class Time(val seconds: Int, override val side: TargetSide = TargetSide.BILATERAL) : ProgramTarget

    fun description(): String = when (this) {
        is Reps -> targetDescription(ExerciseTargetType.REPS, reps, null, DEFAULT_DURATION_SECONDS, side)
        is RepRange -> targetDescription(ExerciseTargetType.REPS, minReps, maxReps, DEFAULT_DURATION_SECONDS, side)
        is Time -> targetDescription(ExerciseTargetType.TIME, 1, null, seconds, side)
    }
}

@Serializable
data class ProgramWorkout(
    val name: String,
    val exerciseKeys: List<String>,
    val days: List<String>,
)

@Serializable
sealed interface ProgramExerciseAction {
    @Serializable
    @SerialName("reuse")
    data class Reuse(val exerciseId: String) : ProgramExerciseAction

    @Serializable
    @SerialName("skip")
    data object Skip : ProgramExerciseAction
}

data class ProgramImportProblem(
    val code: String,
    val message: String,
    val exerciseKey: String? = null,
    val workoutIndex: Int? = null,
)

data class ProgramFieldDifference(val field: String, val incoming: String, val existing: String)

data class ProgramExercisePreview(
    val key: String,
    val nameMatch: Exercise?,
    val reusedExercise: Exercise?,
    val skipped: Boolean,
    val differences: List<ProgramFieldDifference>,
)

data class ProgramScheduleOverlap(val day: DayOfWeek, val existingWorkouts: List<String>, val incomingWorkouts: List<String>)

data class ProgramImportPreview(
    val exercises: List<ProgramExercisePreview>,
    val workoutCount: Int,
    val problems: List<ProgramImportProblem>,
    val scheduleOverlaps: List<ProgramScheduleOverlap>,
) {
    val newExerciseCount: Int get() = exercises.count { !it.skipped && it.reusedExercise == null }
    val reusedExerciseCount: Int get() = exercises.count { it.reusedExercise != null }
}

object ProgramJson {
    private val json = Json { prettyPrint = true }

    fun decode(text: String): WorkoutProgram = decodeJson { fromJson(json.parseToJsonElement(text)) }

    fun encode(program: WorkoutProgram): String = encodeJson {
        json.encodeToString(WorkoutProgram.serializer(), program)
    }

    fun fromJson(element: JsonElement): WorkoutProgram = decodeJson {
        val objectValue = element as? JsonObject
            ?: throw WorkoutException("invalid_program", "The program must be a JSON object")
        val version = (objectValue["version"] as? JsonPrimitive)
            ?.takeUnless { it.isString }?.intOrNull
            ?: throw WorkoutException("invalid_program", "Program version must be an integer")
        requireProgramVersion(version)
        (objectValue["exercises"] as? JsonArray)?.forEachIndexed { index, item ->
            val exercise = item as? JsonObject ?: return@forEachIndexed
            exercise.rejectQuotedNumbers("exercises[$index]", "sets", "startingWeightLb", "increaseLb", "decreaseLb")
            (exercise["target"] as? JsonObject)?.checkTargetNumbers("exercises[$index].target")
            (exercise["progression"] as? JsonObject)?.rejectQuotedNumbers("exercises[$index].progression", "step", "cap")
            val ladder = exercise["movementLadder"] as? JsonObject
            ladder?.rejectQuotedNumbers("exercises[$index].movementLadder", "currentRung")
            (ladder?.get("rungs") as? JsonArray)?.forEachIndexed rung@{ position, value ->
                val rung = value as? JsonObject ?: return@rung
                val path = "exercises[$index].movementLadder.rungs[$position]"
                rung.rejectQuotedNumbers(path, "sets")
                (rung["target"] as? JsonObject)?.checkTargetNumbers("$path.target")
            }
        }
        json.decodeFromJsonElement(WorkoutProgram.serializer(), objectValue)
    }

    fun toJson(program: WorkoutProgram): JsonObject = encodeJson {
        json.encodeToJsonElement(WorkoutProgram.serializer(), program) as JsonObject
    }

    fun decodeProgression(element: JsonElement): Progression? = decodeJson {
        if (element == JsonNull) return@decodeJson null
        val rule = element as? JsonObject
            ?: throw WorkoutException("invalid_progression", "Progression must be a JSON object or null.")
        rule.rejectQuotedNumbers("progression", "step", "cap")
        json.decodeFromJsonElement(Progression.serializer(), rule)
    }

    fun decodeActions(element: JsonElement): Map<String, ProgramExerciseAction> = decodeJson {
        (element as? JsonObject ?: throw WorkoutException("invalid_program", "Exercise actions must be an object"))
            .mapValues { (_, action) -> json.decodeFromJsonElement(ProgramExerciseAction.serializer(), action) }
    }

    private fun JsonObject.checkTargetNumbers(path: String) =
        rejectQuotedNumbers(path, "reps", "minReps", "maxReps", "seconds")

    private fun JsonObject.rejectQuotedNumbers(path: String, vararg fields: String) {
        val field = fields.firstOrNull { (get(it) as? JsonPrimitive)?.isString == true }
        if (field != null) {
            throw WorkoutException("invalid_program", "Expected a JSON number for $path.$field")
        }
    }

    private inline fun <T> encodeJson(encode: () -> T): T = try {
        encode()
    } catch (_: SerializationException) {
        throw WorkoutException("invalid_program", "A local plan contains a value that cannot be exported")
    }

    private inline fun <T> decodeJson(decode: () -> T): T = try {
        decode()
    } catch (error: SerializationException) {
        val detail = error.message?.lineSequence()?.firstOrNull()?.substringBefore(" at path: $")?.take(180)
        throw WorkoutException("invalid_program", detail ?: "Invalid program JSON")
    }
}

internal fun requireProgramVersion(version: Int) {
    if (version != PROGRAM_VERSION) {
        throw WorkoutException("unsupported_program_version", "Program version $version is not supported")
    }
}

internal fun Exercise.target(): ProgramTarget = when (targetType) {
    ExerciseTargetType.REPS -> if (maxRepCount == null) ProgramTarget.Reps(repCount, targetSide)
    else ProgramTarget.RepRange(repCount, maxRepCount, targetSide)
    ExerciseTargetType.TIME -> ProgramTarget.Time(durationSeconds, targetSide)
}

internal fun Exercise.toProgramExercise(keysById: Map<String, String>) = ProgramExercise(
    key = name,
    name = name,
    sets = setCount,
    target = target(),
    startingWeightLb = currentWeightLb,
    increaseLb = increaseLb,
    decreaseLb = decreaseLb,
    progression = progression,
    movementLadder = movementLadder?.let { ladder ->
        ProgramMovementLadder(
            rungs = ladder.rungs.map { rung ->
                val key = keysById[rung.exerciseId]
                    ?: throw WorkoutException("invalid_program", "Exercise \"$name\" uses an unavailable movement.")
                ProgramMovementRung(key, rung.sets, rung.target)
            },
            currentRung = ladder.currentRung,
        )
    },
)
