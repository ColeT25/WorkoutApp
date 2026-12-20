package com.workoutapp.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
sealed interface Progression {
    @Serializable
    @SerialName("weight")
    data class Weight(val step: Double, val cap: Double? = null) : Progression

    @Serializable
    @SerialName("reps")
    data class Reps(val step: Int, val cap: Int? = null) : Progression

    @Serializable
    @SerialName("hold_duration")
    data class HoldDuration(val step: Int, val cap: Int? = null) : Progression

    @Serializable
    @SerialName("sets")
    data class Sets(val step: Int, val cap: Int? = null) : Progression
}

fun Progression.description(): String = when (this) {
    is Progression.Weight -> progressionDescription("Weight", step, cap, " lb")
    is Progression.Reps -> progressionDescription("Reps", step, cap)
    is Progression.HoldDuration -> progressionDescription("Hold duration", step, cap, " sec")
    is Progression.Sets -> progressionDescription("Sets", step, cap)
}

private fun progressionDescription(dimension: String, step: Number, cap: Number?, unit: String = ""): String {
    val increment = step.toString().removeSuffix(".0")
    val limit = cap?.let { ", cap ${it.toString().removeSuffix(".0")}$unit" }.orEmpty()
    return "$dimension +$increment$unit$limit"
}

internal fun Exercise.validateProgression(hasLadder: Boolean = movementLadder != null) {
    val rule = progression ?: return
    fun invalid(message: String): Nothing = throw WorkoutException("invalid_progression", message)

    if (hasLadder) invalid("Use one progression dimension. Remove the movement ladder to set a numeric step.")
    if (increaseLb != 0.0 || (rule !is Progression.Weight && decreaseLb != 0.0)) {
        invalid("Use the selected progression step. Weight decrease is available only with weight progression.")
    }
    when (rule) {
        is Progression.Weight -> {
            if (!rule.step.isFinite() || rule.step <= 0.0) invalid("Weight step must be finite and positive.")
            if (rule.cap?.let { !it.isFinite() || it < currentWeightLb } == true) {
                invalid("Weight cap must be finite and at least the current weight.")
            }
        }
        is Progression.Reps -> {
            if (targetType != ExerciseTargetType.REPS) invalid("Reps progression requires a reps target.")
            validateCountProgression(rule.step, rule.cap, maxRepCount ?: repCount, "Rep target")
        }
        is Progression.HoldDuration -> {
            if (targetType != ExerciseTargetType.TIME) invalid("Hold progression requires a time target.")
            validateCountProgression(rule.step, rule.cap, durationSeconds, "Hold duration")
        }
        is Progression.Sets -> validateCountProgression(rule.step, rule.cap, setCount, "Set count")
    }
}

private fun validateCountProgression(step: Int, cap: Int?, current: Int, target: String) {
    if (step <= 0 || (cap != null && cap < current)) {
        throw WorkoutException("invalid_progression", "$target step must be positive and the cap must be at least the current target.")
    }
}

internal fun Exercise.afterSession(entry: SessionExercise): Exercise {
    if (movementLadder != null || progression != entry.performedProgression) return this
    val completed = entry.outcome == ExerciseOutcome.COMPLETED &&
        (entry.performedMaxRepCount == null || entry.upperRepTargetReached == true)
    val tooHard = entry.outcome == ExerciseOutcome.TOO_HARD
    return when (val rule = progression) {
        null -> when {
            completed -> copy(currentWeightLb = (currentWeightLb + entry.performedIncreaseLb).coerceAtMost(Double.MAX_VALUE))
            tooHard -> copy(currentWeightLb = (currentWeightLb - entry.performedDecreaseLb).coerceAtLeast(0.0))
            else -> this
        }
        is Progression.Weight -> when {
            completed -> copy(currentWeightLb = (currentWeightLb + rule.step).coerceAtMost(rule.cap ?: Double.MAX_VALUE))
            tooHard -> copy(currentWeightLb = (currentWeightLb - entry.performedDecreaseLb).coerceAtLeast(0.0))
            else -> this
        }
        is Progression.Reps -> if (completed && entry.performedTargetType == ExerciseTargetType.REPS) {
            val upper = maxRepCount ?: repCount
            val shift = nextCount(upper, rule.step, rule.cap) - upper
            copy(repCount = repCount + shift, maxRepCount = maxRepCount?.plus(shift))
        } else this
        is Progression.HoldDuration -> if (completed && entry.performedTargetType == ExerciseTargetType.TIME) {
            copy(durationSeconds = nextCount(durationSeconds, rule.step, rule.cap))
        } else this
        is Progression.Sets -> if (completed) copy(setCount = nextCount(setCount, rule.step, rule.cap)) else this
    }
}

private fun nextCount(current: Int, step: Int, cap: Int?): Int =
    (current.toLong() + step).coerceAtMost((cap ?: Int.MAX_VALUE).toLong()).toInt()
