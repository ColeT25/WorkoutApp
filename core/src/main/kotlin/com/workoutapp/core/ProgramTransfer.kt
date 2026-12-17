package com.workoutapp.core

import java.time.DayOfWeek
import java.util.TreeMap
import java.util.TreeSet

class ProgramTransfer internal constructor(
    private val repository: WorkoutRepository,
    private val ids: IdGenerator,
) {
    fun exportProgram(): WorkoutProgram = repository.transaction {
        val exercises = repository.listExercises().sortedBy { it.name }
        val keysById = exercises.associate { it.id to it.name }
        val workouts = repository.listWorkouts().sortedBy { it.name }.map { workout ->
            ProgramWorkout(
                name = workout.name,
                exerciseKeys = workout.exercises.sortedBy { it.position }.map { ref ->
                    keysById[ref.exerciseId] ?: throw WorkoutException(
                        "invalid_program",
                        "Workout \"${workout.name}\" refers to an unavailable exercise",
                    )
                },
                days = workout.scheduledDays.sorted().map { it.name },
            )
        }
        WorkoutProgram(PROGRAM_VERSION, exercises.map { it.toProgramExercise(keysById) }, workouts)
    }

    fun preview(
        program: WorkoutProgram,
        actions: Map<String, ProgramExerciseAction> = emptyMap(),
    ): ProgramImportPreview = repository.transaction { assess(program, actions) }

    fun importProgram(
        program: WorkoutProgram,
        actions: Map<String, ProgramExerciseAction> = emptyMap(),
        allowScheduleOverlap: Boolean = false,
        reviewed: ProgramImportPreview? = null,
    ): ProgramImportPreview = repository.transaction {
        val preview = assess(program, actions)
        if (reviewed != null && preview != reviewed) {
            throw WorkoutException("program_preview_changed", "Local plans changed. Review the updated preview before importing.")
        }
        preview.problems.firstOrNull()?.let { throw WorkoutException(it.code, it.message) }
        if (preview.scheduleOverlaps.isNotEmpty() && !allowScheduleOverlap) {
            val days = preview.scheduleOverlaps.joinToString { it.day.name }
            throw WorkoutException("program_schedule_overlap", "Multiple workouts would be scheduled on $days")
        }

        val exerciseIds = preview.exercises.filterNot { it.skipped }.associate {
            it.key to (it.reusedExercise?.id ?: ids.nextId())
        }
        program.exercises.zip(preview.exercises).forEach { (exercise, resolution) ->
            if (!resolution.skipped && resolution.reusedExercise == null) {
                val ladder = exercise.movementLadder?.resolve(exerciseIds::getValue)
                repository.insertExercise(exercise.toExercise(exerciseIds.getValue(exercise.key)).copy(movementLadder = ladder))
            }
        }
        program.workouts.forEach { workout ->
            repository.insertWorkout(
                Workout(
                    id = ids.nextId(),
                    name = workout.name.trim(),
                    exercises = workout.exerciseKeys.mapIndexed { position, key ->
                        WorkoutExerciseRef(exerciseIds.getValue(key), position)
                    },
                    scheduledDays = workout.days.map(DayOfWeek::valueOf).toSet(),
                ),
            )
        }
        preview
    }

    private fun assess(program: WorkoutProgram, actions: Map<String, ProgramExerciseAction>): ProgramImportPreview {
        requireProgramVersion(program.version)
        val keys = program.exercises.map { it.key }.toSet()
        if (keys.size != program.exercises.size || keys.any(String::isBlank) || !keys.containsAll(actions.keys)) {
            throw WorkoutException("invalid_program", "Exercise keys must be unique and nonblank, and actions must use those keys")
        }

        val problems = mutableListOf<ProgramImportProblem>()
        if (repository.listSessions().any { it.status == SessionStatus.ACTIVE }) {
            problems += ProgramImportProblem("active_session", "Finish or cancel the active workout before importing a program.")
        }
        val localExercises = repository.listExercises(includeArchived = true)
        val localById = localExercises.associateBy { it.id }
        val localByName = TreeMap<String, Exercise>(String.CASE_INSENSITIVE_ORDER)
        localExercises.forEach { localByName.putIfAbsent(it.name, it) }
        val createdNames = TreeSet(String.CASE_INSENSITIVE_ORDER)
        val exercises = program.exercises.map { exercise ->
            val name = exercise.name.trim()
            val nameMatch = localByName[name]
            val nameDifferences = nameMatch?.let { exercise.differencesFrom(it) }.orEmpty()
            val action = actions[exercise.key]
            val skipped = action == ProgramExerciseAction.Skip
            val reused = when (action) {
                is ProgramExerciseAction.Reuse -> localById[action.exerciseId]?.takeUnless { it.archived }.also {
                    if (it == null) {
                        problems += ProgramImportProblem("program_mapping", "Choose an active exercise to reuse for \"$name\".")
                    }
                }
                ProgramExerciseAction.Skip -> null
                null -> nameMatch?.takeIf { !it.archived && nameDifferences.isEmpty() }
            }
            if (action == null && reused == null) {
                val incoming = exercise.toExercise("")
                try {
                    validateExerciseValues(
                        incoming.name, incoming.setCount, incoming.repCount, incoming.currentWeightLb,
                        incoming.increaseLb, incoming.decreaseLb, incoming.durationSeconds, incoming.targetType, incoming.maxRepCount,
                    )
                } catch (error: WorkoutException) {
                    problems += ProgramImportProblem(error.code, "Exercise \"$name\": ${error.message}")
                }
                if (nameMatch != null || !createdNames.add(name)) {
                    problems += ProgramImportProblem(
                        "duplicate_exercise",
                        "Exercise \"$name\" has a name conflict. Rename it, map it to an active exercise, or skip it.",
                    )
                }
            }
            ProgramExercisePreview(
                key = exercise.key,
                nameMatch = nameMatch,
                reusedExercise = reused,
                skipped = skipped,
                differences = if (reused == null || reused == nameMatch) nameDifferences else exercise.differencesFrom(reused),
            )
        }

        val exerciseByKey = exercises.associateBy { it.key }
        val incomingByKey = program.exercises.associateBy { it.key }
        program.exercises.zip(exercises).filterNot { it.second.skipped }.forEach { (exercise, resolution) ->
            try {
                val incomingLadder = exercise.movementLadder?.resolve { key ->
                    val linked = exerciseByKey[key]
                    if (key == exercise.key || linked == null || linked.skipped ||
                        incomingByKey.getValue(key).movementLadder != null || linked.reusedExercise?.movementLadder != null
                    ) {
                        throw WorkoutException("program_reference", "Use active movements without ladders for rung \"$key\".")
                    }
                    linked.reusedExercise?.let { "local:${it.id}" } ?: "incoming:$key"
                }
                incomingLadder?.validate()
                resolution.reusedExercise?.let { local ->
                    val localLadder = local.movementLadder?.let { ladder ->
                        ladder.copy(rungs = ladder.rungs.map { it.copy(exerciseId = "local:${it.exerciseId}") })
                    }
                    if (incomingLadder != localLadder) {
                        throw WorkoutException(
                            "program_mapping",
                            "The local progression differs. Map to an exercise with the same ladder and current rung, or rename the incoming exercise.",
                        )
                    }
                }
            } catch (error: WorkoutException) {
                problems += ProgramImportProblem(error.code, "Exercise \"${exercise.name}\": ${error.message}")
            }
        }

        val existingWorkouts = repository.listWorkouts(includeArchived = true)
        val workoutNames = TreeSet(String.CASE_INSENSITIVE_ORDER)
        existingWorkouts.mapTo(workoutNames) { it.name }
        val incomingByDay = mutableMapOf<DayOfWeek, MutableList<String>>()
        program.workouts.forEach { workout ->
            val name = workout.name.trim()
            try {
                validateWorkoutName(name)
            } catch (error: WorkoutException) {
                problems += ProgramImportProblem(error.code, error.message)
            }
            if (!workoutNames.add(name)) {
                problems += ProgramImportProblem("duplicate_workout", "Workout \"$name\" has a name conflict. Rename or skip it.")
            }

            val usedKeys = mutableSetOf<String>()
            val reusedIds = mutableSetOf<String>()
            workout.exerciseKeys.forEach { key ->
                val resolution = exerciseByKey[key]
                val reused = resolution?.reusedExercise
                when {
                    resolution == null ->
                        problems += ProgramImportProblem("program_reference", "Workout \"$name\" uses unknown exercise key \"$key\".")
                    resolution.skipped ->
                        problems += ProgramImportProblem("program_reference", "Workout \"$name\" uses skipped exercise \"$key\". Remove or restore it.")
                    !usedKeys.add(key) || (reused != null && !reusedIds.add(reused.id)) ->
                        problems += ProgramImportProblem("program_reference", "Workout \"$name\" uses the same exercise more than once.")
                }
            }

            val days = workout.days.mapNotNull { value -> DayOfWeek.entries.firstOrNull { it.name == value } }
            if (days.size != workout.days.size || days.distinct().size != days.size) {
                problems += ProgramImportProblem("program_schedule", "Workout \"$name\" has an invalid or repeated weekday.")
            }
            days.distinct().forEach { day -> incomingByDay.getOrPut(day, ::mutableListOf).add(name) }
        }

        val overlaps = incomingByDay.toSortedMap().mapNotNull { (day, incoming) ->
            val existing = existingWorkouts.filter { !it.archived && day in it.scheduledDays }.map { it.name }
            if (existing.size + incoming.size > 1) ProgramScheduleOverlap(day, existing, incoming) else null
        }
        return ProgramImportPreview(exercises, program.workouts.size, problems, overlaps)
    }
}

fun ProgramExercise.differencesFrom(exercise: Exercise): List<ProgramFieldDifference> {
    return buildList {
        fun compare(field: String, incoming: Any, existing: Any) {
            if (incoming != existing) add(ProgramFieldDifference(field, incoming.toString(), existing.toString()))
        }
        compare("Name", name.trim(), exercise.name)
        compare("Sets", sets, exercise.setCount)
        compare("Target", target.description(), exercise.target().description())
        compare("Weight (lb)", startingWeightLb, exercise.currentWeightLb)
        compare("Increase (lb)", increaseLb, exercise.increaseLb)
        compare("Decrease (lb)", decreaseLb, exercise.decreaseLb)
        compare(
            "Progression",
            if (movementLadder == null) "Weight" else "Movement ladder",
            if (exercise.movementLadder == null) "Weight" else "Movement ladder",
        )
    }
}
