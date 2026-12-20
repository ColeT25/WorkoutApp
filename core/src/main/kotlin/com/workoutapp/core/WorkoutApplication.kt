package com.workoutapp.core

import java.time.DayOfWeek

class WorkoutException(
    val code: String,
    override val message: String,
) : IllegalArgumentException(message)

class WorkoutApplication(
    private val repository: WorkoutRepository,
    private val clock: WorkoutClock = SystemWorkoutClock(),
    private val ids: IdGenerator = UuidIdGenerator(),
) {
    val programs = ProgramTransfer(repository, ids)

    fun createExercise(
        name: String,
        setCount: Int,
        repCount: Int,
        currentWeightLb: Double,
        increaseLb: Double,
        decreaseLb: Double,
        targetType: ExerciseTargetType = ExerciseTargetType.REPS,
        durationSeconds: Int = DEFAULT_DURATION_SECONDS,
        maxRepCount: Int? = null,
        targetSide: TargetSide = TargetSide.BILATERAL,
        progression: Progression? = null,
    ): Exercise = repository.transaction {
        validateExerciseValues(name, setCount, repCount, currentWeightLb, increaseLb, decreaseLb, durationSeconds, targetType, maxRepCount)
        if (repository.listExercises(includeArchived = true).any { it.name.equals(name.trim(), ignoreCase = true) }) {
            throw WorkoutException("duplicate_exercise", "An exercise with this name already exists")
        }
        Exercise(
            id = ids.nextId(),
            name = name.trim(),
            setCount = setCount,
            repCount = repCount,
            currentWeightLb = currentWeightLb,
            increaseLb = increaseLb,
            decreaseLb = decreaseLb,
            targetType = targetType,
            durationSeconds = durationSeconds,
            maxRepCount = maxRepCount,
            targetSide = targetSide,
            progression = progression,
        ).also { it.validateProgression() }.also(repository::insertExercise)
    }

    fun updateExercise(
        id: String,
        name: String,
        setCount: Int,
        repCount: Int,
        currentWeightLb: Double,
        increaseLb: Double,
        decreaseLb: Double,
        targetType: ExerciseTargetType = ExerciseTargetType.REPS,
        durationSeconds: Int = DEFAULT_DURATION_SECONDS,
        maxRepCount: Int? = null,
        targetSide: TargetSide = TargetSide.BILATERAL,
        progression: Progression? = null,
        replaceProgression: Boolean = progression != null,
    ): Exercise = repository.transaction {
        val existing = requireExercise(id)
        validateExerciseValues(name, setCount, repCount, currentWeightLb, increaseLb, decreaseLb, durationSeconds, targetType, maxRepCount)
        if (repository.listExercises(includeArchived = true).any {
                it.id != id && it.name.equals(name.trim(), ignoreCase = true)
            }
        ) {
            throw WorkoutException("duplicate_exercise", "An exercise with this name already exists")
        }
        existing.copy(
            name = name.trim(),
            setCount = setCount,
            repCount = repCount,
            currentWeightLb = currentWeightLb,
            increaseLb = increaseLb,
            decreaseLb = decreaseLb,
            targetType = targetType,
            durationSeconds = durationSeconds,
            maxRepCount = maxRepCount,
            targetSide = targetSide,
            progression = if (replaceProgression) progression else existing.progression,
        ).also { it.validateProgression() }.also(repository::updateExercise)
    }

    fun setMovementLadder(id: String, rungs: List<MovementRung>): Exercise = repository.transaction {
        ensureNoActiveSession()
        val exercise = requireExercise(id)
        if (exercise.archived) throw WorkoutException("archived_exercise", "Archived exercises cannot use a ladder")
        val ladder = if (rungs.isEmpty()) null else {
            val currentId = exercise.movementLadder?.current?.exerciseId
            MovementLadder(rungs.toList(), rungs.indexOfFirst { it.exerciseId == currentId }.coerceAtLeast(0))
                .also { ladder ->
                    ladder.validate()
                    val active = repository.listExercises()
                    if (active.any { linked -> linked.movementLadder?.rungs?.any { it.exerciseId == id } == true }) {
                        throw WorkoutException("invalid_ladder", "This exercise is already used as a movement in a ladder.")
                    }
                    val available = active.filter { it.id != id && it.movementLadder == null }.map { it.id }.toSet()
                    if (ladder.rungs.any { it.exerciseId !in available }) {
                        throw WorkoutException("invalid_ladder", "Link active movements that do not have ladders of their own.")
                    }
                }
        }
        if (ladder != null && exercise.progression != null) {
            exercise.copy(movementLadder = ladder, progression = null, increaseLb = 0.0, decreaseLb = 0.0)
                .also(repository::updateExercise)
        } else {
            exercise.copy(movementLadder = ladder).also(repository::updateExercise)
        }
    }

    fun selectEasierMovement(id: String, rung: Int): Exercise = repository.transaction {
        ensureNoActiveSession()
        val exercise = requireExercise(id)
        val ladder = requireLadder(exercise)
        validateEasierRung(rung, ladder.currentRung)
        exercise.copy(movementLadder = ladder.copy(currentRung = rung)).also(repository::updateExercise)
    }

    fun archiveExercise(id: String): Exercise = repository.transaction {
        val exercise = requireExercise(id)
        if (exercise.movementLadder != null && activeSession() != null) {
            throw WorkoutException("active_session", "Finish or cancel the active workout before archiving a ladder.")
        }
        if (repository.listWorkouts().any { workout -> workout.exercises.any { it.exerciseId == id } }) {
            throw WorkoutException("exercise_in_use", "Remove the exercise from active workouts before archiving it")
        }
        if (repository.listExercises().any { it.movementLadder?.rungs?.any { rung -> rung.exerciseId == id } == true }) {
            throw WorkoutException("exercise_in_use", "Remove the movement from active ladders before archiving it")
        }
        exercise.copy(archived = true).also(repository::updateExercise)
    }

    fun createWorkout(name: String): Workout {
        ensureNoActiveSession()
        validateWorkoutName(name)
        if (repository.listWorkouts(includeArchived = true).any { it.name.equals(name.trim(), ignoreCase = true) }) {
            throw WorkoutException("duplicate_workout", "A workout with this name already exists")
        }
        return Workout(id = ids.nextId(), name = name.trim()).also(repository::insertWorkout)
    }

    fun updateWorkout(id: String, name: String): Workout {
        ensureNoActiveSession()
        val existing = requireWorkout(id)
        validateWorkoutName(name)
        if (repository.listWorkouts(includeArchived = true).any {
                it.id != id && it.name.equals(name.trim(), ignoreCase = true)
            }
        ) {
            throw WorkoutException("duplicate_workout", "A workout with this name already exists")
        }
        return existing.copy(name = name.trim()).also(repository::updateWorkout)
    }

    fun archiveWorkout(id: String): Workout {
        ensureNoActiveSession()
        return requireWorkout(id).copy(archived = true).also(repository::updateWorkout)
    }

    fun addExerciseToWorkout(workoutId: String, exerciseId: String): Workout {
        ensureNoActiveSession()
        val workout = requireWorkout(workoutId)
        val exercise = requireExercise(exerciseId)
        if (exercise.archived) throw WorkoutException("archived_exercise", "Archived exercises cannot be added")
        if (workout.exercises.any { it.exerciseId == exerciseId }) {
            throw WorkoutException("duplicate_workout_exercise", "The exercise is already in this workout")
        }
        val updated = workout.copy(
            exercises = workout.exercises + WorkoutExerciseRef(exerciseId, workout.exercises.size),
        )
        repository.updateWorkoutExercises(workoutId, updated.exercises)
        return updated
    }

    fun removeExerciseFromWorkout(workoutId: String, exerciseId: String): Workout {
        ensureNoActiveSession()
        val workout = requireWorkout(workoutId)
        val updated = workout.copy(
            exercises = workout.exercises.filterNot { it.exerciseId == exerciseId }
                .mapIndexed { index, ref -> ref.copy(position = index) },
        )
        repository.updateWorkoutExercises(workoutId, updated.exercises)
        return updated
    }

    fun reorderWorkoutExercises(workoutId: String, exerciseIds: List<String>): Workout {
        ensureNoActiveSession()
        val workout = requireWorkout(workoutId)
        val expected = workout.exercises.map { it.exerciseId }.toSet()
        if (exerciseIds.size != expected.size || exerciseIds.toSet() != expected) {
            throw WorkoutException("invalid_order", "The reordered list must contain each workout exercise exactly once")
        }
        val updated = workout.copy(
            exercises = exerciseIds.mapIndexed { index, id -> WorkoutExerciseRef(id, index) },
        )
        repository.updateWorkoutExercises(workoutId, updated.exercises)
        return updated
    }

    fun assignWorkoutToDays(workoutId: String, days: Set<DayOfWeek>): Workout {
        ensureNoActiveSession()
        val workout = requireWorkout(workoutId)
        val updated = workout.copy(scheduledDays = days)
        repository.updateWorkoutSchedule(workoutId, days)
        return updated
    }

    fun startSession(
        workoutId: String,
        localDate: String = clock.today(),
        substitutions: Map<String, String> = emptyMap(),
        additionalExerciseIds: List<String> = emptyList(),
    ): WorkoutSession = repository.transaction {
        ensureNoActiveSession()
        val workout = requireWorkout(workoutId)
        if (workout.archived) throw WorkoutException("archived_workout", "Archived workouts cannot be started")
        if (workout.exercises.isEmpty()) throw WorkoutException("empty_workout", "A workout must contain at least one exercise")
        val plannedIds = workout.exercises.map { it.exerciseId }.toSet()
        if (substitutions.keys.any { it !in plannedIds }) {
            throw WorkoutException("invalid_substitution", "Substitutions must refer to exercises in this workout")
        }
        val performedIds = workout.exercises.map { it.exerciseId }.map { substitutions[it] ?: it }
        if (performedIds.size != performedIds.toSet().size) {
            throw WorkoutException("duplicate_substitution", "An exercise cannot be performed more than once in a workout")
        }
        if (additionalExerciseIds.size != additionalExerciseIds.toSet().size) {
            throw WorkoutException("duplicate_session_exercise", "An exercise can only appear once in a session")
        }
        if (additionalExerciseIds.any { it in plannedIds || it in performedIds }) {
            throw WorkoutException("duplicate_session_exercise", "An exercise can only appear once in a session")
        }
        val sessionExercises = workout.exercises.sortedBy { it.position }.mapIndexed { index, ref ->
            val planned = requireExercise(ref.exerciseId)
            if (planned.archived) {
                throw WorkoutException("archived_exercise", "Workout contains an archived exercise")
            }
            val performed = substitutions[planned.id]?.let(::requireExercise) ?: planned
            if (performed.archived) {
                throw WorkoutException("archived_exercise", "Archived exercises cannot be substituted")
            }
            snapshotExercise(index, planned, performed)
        }
        val additionalSessionExercises = additionalExerciseIds.mapIndexed { offset, exerciseId ->
            val exercise = requireExercise(exerciseId)
            if (exercise.archived) {
                throw WorkoutException("archived_exercise", "Archived exercises cannot be added to a session")
            }
            snapshotExercise(sessionExercises.size + offset, exercise, isAdHoc = true)
        }
        val entries = sessionExercises + additionalSessionExercises
        if (entries.distinctBy { it.performedExerciseId }.size != entries.size) {
            throw WorkoutException("duplicate_session_exercise", "A movement can only be performed once in a session")
        }
        WorkoutSession(
            id = ids.nextId(),
            workoutId = workout.id,
            workoutName = workout.name,
            localDate = localDate,
            startedAt = clock.now(),
            exercises = entries,
        ).also(repository::insertSession)
    }

    fun selectEasierSessionMovement(sessionId: String, sessionExerciseId: String, rung: Int): WorkoutSession =
        repository.transaction {
            val session = requireActiveSession(sessionId)
            val entry = session.exercises.firstOrNull { it.id == sessionExerciseId }
                ?: throw WorkoutException("missing_session_exercise", "The exercise is not in this session")
            if (entry.outcome != null) throw WorkoutException("logged_exercise", "The movement cannot change after logging")
            val level = entry.performedMovementLevel
                ?: throw WorkoutException("invalid_ladder", "This exercise does not use a movement ladder")
            validateEasierRung(rung, level.rung)
            val owner = requireExercise(level.ladderExerciseId)
            val ladder = requireLadder(owner)
            val movement = ladder.rungs[rung]
            if (session.exercises.any { it.id != entry.id && it.performedExerciseId == movement.exerciseId }) {
                throw WorkoutException("duplicate_session_exercise", "A movement can only be performed once in a session")
            }
            val performed = movement.applyTo(requireExercise(movement.exerciseId))
            val updated = entry.copy(
                performedExerciseId = performed.id,
                performedExerciseName = performed.name,
                performedSetCount = performed.setCount,
                performedRepCount = performed.repCount,
                performedTargetType = performed.targetType,
                performedDurationSeconds = performed.durationSeconds,
                performedMaxRepCount = performed.maxRepCount,
                performedTargetSide = performed.targetSide,
                performedWeightLb = performed.currentWeightLb,
                performedMovementLevel = ladder.level(owner.id, rung),
            )
            session.copy(exercises = session.exercises.map { if (it.id == entry.id) updated else it })
                .also(repository::updateSession)
        }

    fun updateSessionExercise(
        sessionId: String,
        sessionExerciseId: String,
        targets: Exercise,
    ): WorkoutSession = repository.transaction {
        val session = requireActiveSession(sessionId)
        val entry = session.exercises.firstOrNull { it.id == sessionExerciseId }
            ?: throw WorkoutException("missing_session_exercise", "The exercise is not in this session")
        if (entry.outcome != null) {
            throw WorkoutException("logged_exercise", "Targets cannot change after an outcome is recorded")
        }
        if (targets.id != entry.performedExerciseId || targets.name != entry.performedExerciseName) {
            throw WorkoutException("invalid_session_exercise", "Only the targets of this exercise can change")
        }
        if (entry.performedMovementLevel != null &&
            (targets.currentWeightLb != 0.0 || targets.increaseLb != 0.0 || targets.decreaseLb != 0.0)
        ) {
            throw WorkoutException("invalid_session_exercise", "Movement ladder entries use bodyweight targets.")
        }
        validateExerciseValues(
            targets.name, targets.setCount, targets.repCount, targets.currentWeightLb, targets.increaseLb,
            targets.decreaseLb, targets.durationSeconds, targets.targetType, targets.maxRepCount,
        )
        if (entry.performedProgression != null &&
            (targets.increaseLb != entry.performedIncreaseLb || targets.decreaseLb != entry.performedDecreaseLb)
        ) {
            throw WorkoutException("invalid_session_exercise", "Edit configured progression in Plans.")
        }
        val edited = entry.copy(
            performedSetCount = targets.setCount,
            performedRepCount = targets.repCount,
            performedWeightLb = targets.currentWeightLb,
            performedIncreaseLb = targets.increaseLb,
            performedDecreaseLb = targets.decreaseLb,
            performedTargetType = targets.targetType,
            performedDurationSeconds = targets.durationSeconds,
            performedMaxRepCount = targets.maxRepCount,
            performedTargetSide = targets.targetSide,
        )
        session.copy(exercises = session.exercises.map { if (it.id == entry.id) edited else it })
            .also(repository::updateSession)
    }

    fun recordExerciseOutcome(
        sessionId: String,
        plannedExerciseId: String,
        outcome: ExerciseOutcome,
        note: String = "",
        upperRepTargetReached: Boolean? = null,
    ): WorkoutSession = repository.transaction {
        val session = requireActiveSession(sessionId)
        val entry = session.exercises.firstOrNull { it.plannedExerciseId == plannedExerciseId }
            ?: throw WorkoutException("missing_session_exercise", "The exercise is not in this session")
        val requiresUpperTarget = entry.performedMaxRepCount != null && outcome == ExerciseOutcome.COMPLETED
        if (requiresUpperTarget && upperRepTargetReached == null) {
            throw WorkoutException("upper_rep_target_required", "For a completed rep range, specify whether every set reached the upper target on all required sides.")
        }
        if (!requiresUpperTarget && upperRepTargetReached != null) {
            throw WorkoutException("invalid_exercise_outcome", "The upper rep target applies only to a completed rep range.")
        }
        val updated = session.copy(
            exercises = session.exercises.map {
                if (it.id == entry.id) it.copy(outcome = outcome, note = note, upperRepTargetReached = upperRepTargetReached)
                else it
            },
        )
        repository.updateSession(updated)
        updated
    }

    fun setKeepNextTargetUnchanged(
        sessionId: String,
        sessionExerciseId: String,
        keepUnchanged: Boolean,
    ): WorkoutSession = repository.transaction {
        val session = requireActiveSession(sessionId)
        val entry = session.exercises.firstOrNull { it.id == sessionExerciseId }
            ?: throw WorkoutException("missing_session_exercise", "The exercise is not in this session")
        session.copy(exercises = session.exercises.map {
            if (it.id == entry.id) it.copy(keepNextTargetUnchanged = keepUnchanged) else it
        }).also(repository::updateSession)
    }

    fun addExerciseToSession(sessionId: String, exerciseId: String): WorkoutSession = repository.transaction {
        val session = requireActiveSession(sessionId)
        val exercise = requireExercise(exerciseId)
        if (exercise.archived) {
            throw WorkoutException("archived_exercise", "Archived exercises cannot be added to a session")
        }
        if (session.exercises.any { it.plannedExerciseId == exerciseId || it.performedExerciseId == exerciseId }) {
            throw WorkoutException("duplicate_session_exercise", "An exercise can only appear once in a session")
        }
        val entry = snapshotExercise(session.exercises.size, exercise, isAdHoc = true)
        if (session.exercises.any {
                it.performedExerciseId == entry.performedExerciseId ||
                    it.performedMovementLevel?.ladderExerciseId == exerciseId
            }
        ) {
            throw WorkoutException("duplicate_session_exercise", "An exercise can only appear once in a session")
        }
        val updated = session.copy(exercises = session.exercises + entry)
        repository.updateSession(updated)
        updated
    }

    fun removeExerciseFromSession(sessionId: String, sessionExerciseId: String): WorkoutSession = repository.transaction {
        val session = requireActiveSession(sessionId)
        val entry = session.exercises.firstOrNull { it.id == sessionExerciseId }
            ?: throw WorkoutException("missing_session_exercise", "The exercise is not in this session")
        if (!entry.isAdHoc) {
            throw WorkoutException("planned_session_exercise", "Planned exercises cannot be removed from a session")
        }
        val updated = session.copy(
            exercises = session.exercises.filterNot { it.id == sessionExerciseId }
                .mapIndexed { index, exercise -> exercise.copy(position = index) },
        )
        repository.updateSession(updated)
        updated
    }

    fun setSessionNote(sessionId: String, note: String): WorkoutSession {
        val session = requireActiveSession(sessionId)
        return session.copy(note = note).also(repository::updateSession)
    }

    fun finishSession(
        sessionId: String,
        note: String? = null,
        advanceMovementEntryIds: Set<String> = emptySet(),
    ): WorkoutSession = repository.transaction {
        val session = repository.getSession(sessionId)
            ?: throw WorkoutException("missing_session", "Session not found")
        if (session.status == SessionStatus.COMPLETED || session.status == SessionStatus.CANCELLED) {
            return@transaction session
        }
        val incomplete = session.exercises.filter { it.outcome == null }
        if (incomplete.isNotEmpty()) {
            throw WorkoutException("incomplete_session", "Every exercise must have an outcome before finishing")
        }
        val entries = session.exercises.associateBy { it.id }
        advanceMovementEntryIds.forEach { id ->
            val entry = entries[id]
            val level = entry?.performedMovementLevel
            if (entry != null && level != null && entry.keepNextTargetUnchanged) return@forEach
            if (entry == null || level == null || !entry.canAdvanceMovement()) {
                throw WorkoutException("movement_not_ready", "Complete the current rung's advancement target before advancing.")
            }
            val exercise = requireExercise(level.ladderExerciseId)
            val ladder = requireLadder(exercise)
            if (ladder.currentRung != level.rung || ladder.current.exerciseId != entry.performedExerciseId ||
                ladder.current.sets != level.sets || ladder.current.target != level.target || ladder.rungs.size != level.rungCount
            ) {
                throw WorkoutException("movement_not_ready", "The ladder changed since the session began.")
            }
            repository.updateExercise(exercise.copy(movementLadder = ladder.copy(currentRung = level.rung + 1)))
        }
        session.exercises.filter { it.performedMovementLevel == null && !it.keepNextTargetUnchanged }.forEach { entry ->
            val exercise = requireExercise(entry.performedExerciseId)
            val next = exercise.afterSession(entry)
            if (next != exercise) repository.updateExercise(next)
        }
        val completed = session.copy(
            status = SessionStatus.COMPLETED,
            completedAt = clock.now(),
            note = note ?: session.note,
        )
        repository.updateSession(completed)
        completed
    }

    fun cancelSession(sessionId: String): WorkoutSession = repository.transaction {
        val session = repository.getSession(sessionId)
            ?: throw WorkoutException("missing_session", "Session not found")
        if (session.status == SessionStatus.CANCELLED) return@transaction session
        if (session.status == SessionStatus.COMPLETED) {
            throw WorkoutException("completed_session", "Completed sessions cannot be cancelled")
        }
        val cancelled = session.copy(status = SessionStatus.CANCELLED)
        repository.updateSession(cancelled)
        cancelled
    }

    fun getTodayWorkouts(day: DayOfWeek): List<Workout> = repository.listWorkouts()
        .filter { day in it.scheduledDays }

    fun listExercises(includeArchived: Boolean = false): List<Exercise> = repository.listExercises(includeArchived)

    fun listWorkouts(includeArchived: Boolean = false): List<Workout> = repository.listWorkouts(includeArchived)

    fun getSession(id: String): WorkoutSession? = repository.getSession(id)

    fun activeSession(): WorkoutSession? = repository.listSessions()
        .firstOrNull { it.status == SessionStatus.ACTIVE }

    fun history(): List<WorkoutSession> = repository.listSessions()
        .filter { it.status == SessionStatus.COMPLETED }
        .sortedWith(compareByDescending<WorkoutSession> { it.localDate }.thenByDescending { it.startedAt })

    private fun snapshotExercise(
        position: Int,
        planned: Exercise,
        selected: Exercise = planned,
        isAdHoc: Boolean = false,
    ): SessionExercise {
        val plannedTarget = planned.movementLadder?.current?.let { it.applyTo(planned) } ?: planned
        val ladder = selected.movementLadder
        val performed = ladder?.current?.let { it.applyTo(requireExercise(it.exerciseId)) } ?: selected
        return SessionExercise(
            id = ids.nextId(),
            position = position,
            plannedExerciseId = planned.id,
            plannedExerciseName = planned.name,
            plannedSetCount = plannedTarget.setCount,
            plannedRepCount = plannedTarget.repCount,
            plannedWeightLb = plannedTarget.currentWeightLb,
            performedExerciseId = performed.id,
            performedExerciseName = performed.name,
            performedSetCount = performed.setCount,
            performedRepCount = performed.repCount,
            performedWeightLb = performed.currentWeightLb,
            performedIncreaseLb = performed.increaseLb,
            performedDecreaseLb = performed.decreaseLb,
            plannedTargetType = plannedTarget.targetType,
            plannedDurationSeconds = plannedTarget.durationSeconds,
            performedTargetType = performed.targetType,
            performedDurationSeconds = performed.durationSeconds,
            isAdHoc = isAdHoc,
            plannedMaxRepCount = plannedTarget.maxRepCount,
            plannedTargetSide = plannedTarget.targetSide,
            performedMaxRepCount = performed.maxRepCount,
            performedTargetSide = performed.targetSide,
            performedMovementLevel = ladder?.level(selected.id, ladder.currentRung),
            performedProgression = performed.progression,
        )
    }

    private fun MovementLadder.level(ownerId: String, rung: Int): MovementLevel {
        val movement = rungs[rung]
        return MovementLevel(ownerId, rung, rungs.size, movement.sets, movement.target, rung == currentRung)
    }

    private fun requireLadder(exercise: Exercise): MovementLadder = exercise.movementLadder
        ?.takeUnless { exercise.archived }
        ?: throw WorkoutException("invalid_ladder", "This exercise does not have an active movement ladder.")

    private fun validateEasierRung(rung: Int, current: Int) {
        if (rung !in 0 until current) throw WorkoutException("invalid_ladder", "Choose a rung earlier in the ladder.")
    }

    private fun ensureNoActiveSession() {
        if (repository.listSessions().any { it.status == SessionStatus.ACTIVE }) {
            throw WorkoutException("active_session", "Plan editing is disabled during an active workout")
        }
    }

    private fun requireExercise(id: String): Exercise = repository.getExercise(id)
        ?: throw WorkoutException("missing_exercise", "Exercise not found: $id")

    private fun requireWorkout(id: String): Workout = repository.getWorkout(id)
        ?: throw WorkoutException("missing_workout", "Workout not found: $id")

    private fun requireActiveSession(id: String): WorkoutSession {
        val session = repository.getSession(id)
            ?: throw WorkoutException("missing_session", "Session not found: $id")
        if (session.status != SessionStatus.ACTIVE) {
            throw WorkoutException("inactive_session", "Only an active session can be changed")
        }
        return session
    }
}

internal fun validateExerciseValues(
    name: String,
    setCount: Int,
    repCount: Int,
    currentWeightLb: Double,
    increaseLb: Double,
    decreaseLb: Double,
    durationSeconds: Int,
    targetType: ExerciseTargetType,
    maxRepCount: Int?,
) {
    if (name.isBlank()) throw WorkoutException("invalid_exercise", "Exercise name is required")
    if (setCount < 1) throw WorkoutException("invalid_exercise", "Set count must be at least 1")
    if (repCount < 1) throw WorkoutException("invalid_exercise", "Rep count must be at least 1")
    if (maxRepCount != null && (targetType != ExerciseTargetType.REPS || maxRepCount <= repCount)) {
        throw WorkoutException("invalid_exercise", "A rep range requires a maximum greater than its minimum and a reps target")
    }
    if (listOf(currentWeightLb, increaseLb, decreaseLb).any { !it.isFinite() || it < 0 }) {
        throw WorkoutException("invalid_exercise", "Weights and progression amounts must be finite and nonnegative")
    }
    if (durationSeconds < 1) throw WorkoutException("invalid_exercise", "Duration must be at least 1 second")
}


internal fun validateWorkoutName(name: String) {
    if (name.isBlank()) throw WorkoutException("invalid_workout", "Workout name is required")
}
