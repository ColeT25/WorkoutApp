package com.workoutapp.core

import kotlinx.serialization.Serializable

@Serializable
data class MovementRung(val exerciseId: String, val sets: Int, val target: ProgramTarget) {
    internal fun validateTarget() {
        val valid = sets > 0 && when (target) {
            is ProgramTarget.Reps -> target.reps > 0
            is ProgramTarget.RepRange -> target.minReps > 0 && target.maxReps > target.minReps
            is ProgramTarget.Time -> target.seconds > 0
        }
        if (!valid) throw WorkoutException("invalid_ladder", "Each rung needs positive sets and a valid target.")
    }

    internal fun applyTo(exercise: Exercise): Exercise = exercise.copy(
        setCount = sets,
        repCount = when (target) {
            is ProgramTarget.Reps -> target.reps
            is ProgramTarget.RepRange -> target.minReps
            is ProgramTarget.Time -> 1
        },
        maxRepCount = (target as? ProgramTarget.RepRange)?.maxReps,
        targetType = if (target is ProgramTarget.Time) ExerciseTargetType.TIME else ExerciseTargetType.REPS,
        durationSeconds = (target as? ProgramTarget.Time)?.seconds ?: DEFAULT_DURATION_SECONDS,
        targetSide = target.side,
        currentWeightLb = 0.0,
        increaseLb = 0.0,
        decreaseLb = 0.0,
        progression = null,
    )
}

@Serializable
data class MovementLadder(val rungs: List<MovementRung>, val currentRung: Int = 0) {
    val current: MovementRung get() = rungs[currentRung]

    internal fun validate() {
        if (rungs.size < 2 || currentRung !in rungs.indices || rungs.map { it.exerciseId }.toSet().size != rungs.size) {
            throw WorkoutException("invalid_ladder", "Use at least two distinct movements and a valid current rung.")
        }
        rungs.forEach { it.validateTarget() }
    }
}

@Serializable
data class MovementLevel(
    val ladderExerciseId: String,
    val rung: Int,
    val rungCount: Int,
    val sets: Int,
    val target: ProgramTarget,
    val isCurrentRung: Boolean,
) {
    val isFinal: Boolean get() = rung == rungCount - 1

    fun label(): String = "Rung ${rung + 1} of $rungCount"

    fun advancementCriteria(): String = when {
        isFinal -> "Final rung"
        !isCurrentRung -> "Easier rung for this workout"
        else -> {
            val threshold = when (target) {
                is ProgramTarget.RepRange -> ProgramTarget.Reps(target.maxReps, target.side)
                else -> target
            }
            "To advance, complete $sets sets of ${threshold.description()}."
        }
    }
}
