package com.workoutapp.agent

import com.workoutapp.core.ExerciseOutcome
import com.workoutapp.core.TargetSide
import com.workoutapp.core.WorkoutApplication
import com.workoutapp.core.WorkoutException
import com.workoutapp.storage.SqlWorkoutRepository
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SessionExerciseEditTest {
    @Test
    fun `edited targets survive restart and progress the plan once without replacing it`() {
        val database = Files.createTempFile("session-edit", ".db")
        try {
            val (past, expected) = JdbcSqlExecutor(database).use { sql ->
                val app = WorkoutApplication(SqlWorkoutRepository(sql))
                val exercise = app.createExercise("Press", 3, 8, 50.0, 5.0, 2.5)
                val workout = app.createWorkout("Strength")
                app.addExerciseToWorkout(workout.id, exercise.id)
                val first = app.startSession(workout.id)
                app.recordExerciseOutcome(first.id, exercise.id, ExerciseOutcome.NOT_COMPLETED, "Skipped")
                val past = app.finishSession(first.id)

                val active = app.startSession(workout.id)
                val entry = active.exercises.single()
                val edited = entry.performedExercise().copy(
                    currentWeightLb = 40.0, setCount = 2, repCount = 6, maxRepCount = 10,
                    targetSide = TargetSide.PER_SIDE, increaseLb = 3.0, decreaseLb = 1.0,
                )
                app.updateSessionExercise(active.id, entry.id, edited)
                assertEquals(exercise, app.listExercises().single())
                past to entry.copy(
                    performedWeightLb = 40.0, performedSetCount = 2, performedRepCount = 6, performedMaxRepCount = 10,
                    performedTargetSide = TargetSide.PER_SIDE, performedIncreaseLb = 3.0, performedDecreaseLb = 1.0,
                )
            }

            JdbcSqlExecutor(database).use { sql ->
                val app = WorkoutApplication(SqlWorkoutRepository(sql))
                val resumed = checkNotNull(app.activeSession())
                assertEquals(expected, resumed.exercises.single())
                assertFailsWith<WorkoutException> {
                    app.recordExerciseOutcome(resumed.id, expected.plannedExerciseId, ExerciseOutcome.COMPLETED)
                }
                app.recordExerciseOutcome(resumed.id, expected.plannedExerciseId, ExerciseOutcome.COMPLETED, "Done", true)
                val finished = app.finishSession(resumed.id)
                assertEquals(finished, app.finishSession(resumed.id))
                assertEquals(past, app.history().single { it.id == past.id })
                val saved = app.history().single { it.id == resumed.id }
                assertEquals(
                    expected.copy(outcome = ExerciseOutcome.COMPLETED, note = "Done", upperRepTargetReached = true),
                    saved.exercises.single(),
                )
                val next = app.startSession(resumed.workoutId).exercises.single()
                val original = past.exercises.single().performedExercise()
                assertEquals(original.copy(currentWeightLb = 53.0), next.performedExercise())
                assertEquals(53.0, next.plannedWeightLb)
            }
        } finally {
            Files.deleteIfExists(database)
        }
    }
}
