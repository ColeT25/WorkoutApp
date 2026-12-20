package com.workoutapp.storage

import com.workoutapp.core.ExerciseTargetType
import com.workoutapp.core.Progression
import com.workoutapp.core.TargetSide
import com.workoutapp.core.WorkoutApplication
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DatabaseMigrationTest {
    @Test
    fun `version one schema migrates directly without losing fixed targets or history`() =
        assertMigration(fromVersion = 1)

    @Test
    fun `version two schema migrates without losing timed targets or history`() =
        assertMigration(fromVersion = 2)

    @Test
    fun `version two schema without a version marker also migrates`() =
        assertMigration(fromVersion = 2, hasVersionMarker = false)

    @Test
    fun `version three preserves weighted per-side range and its recorded upper outcome`() =
        assertMigration(fromVersion = 3)

    @Test
    fun `version four active exercise defaults to progression and resumes with the saved choice`() =
        assertMigration(fromVersion = 4)

    @Test
    fun `version four without a version marker migrates the session flag`() =
        assertMigration(fromVersion = 4, hasVersionMarker = false)

    @Test
    fun `version five preserves the saved workout override and defaults progression to legacy weight`() =
        assertMigration(fromVersion = 5)

    @Test
    fun `configured progression and its active snapshot survive reopening the repository`() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
            val sql = TestSqlExecutor(connection)
            val app = WorkoutApplication(SqlWorkoutRepository(sql))
            val rule = Progression.HoldDuration(5, 25)
            val exercise = app.createExercise(
                "Static hold", 2, 1, 0.0, 0.0, 0.0,
                targetType = ExerciseTargetType.TIME, durationSeconds = 20, progression = rule,
            )
            val workout = app.createWorkout("Generic hold workout")
            app.addExerciseToWorkout(workout.id, exercise.id)
            val started = app.startSession(workout.id)
            val reopened = WorkoutApplication(SqlWorkoutRepository(sql))
            assertEquals(rule, reopened.listExercises().single().progression)
            assertEquals(started, reopened.activeSession())
            assertEquals(rule, reopened.activeSession()?.exercises?.single()?.performedProgression)
        }
    }

    private fun assertMigration(fromVersion: Int, hasVersionMarker: Boolean = true) {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
            val sql = TestSqlExecutor(connection)
            sql.execute(
                """
                CREATE TABLE exercises (
                    id TEXT PRIMARY KEY NOT NULL,
                    name TEXT NOT NULL,
                    set_count INTEGER NOT NULL,
                    rep_count INTEGER NOT NULL,
                    current_weight_lb REAL NOT NULL,
                    increase_lb REAL NOT NULL,
                    decrease_lb REAL NOT NULL,
                    archived INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            sql.execute(
                """
                CREATE TABLE workout_sessions (
                    id TEXT PRIMARY KEY NOT NULL,
                    workout_id TEXT NOT NULL,
                    workout_name TEXT NOT NULL,
                    local_date TEXT NOT NULL,
                    started_at TEXT NOT NULL,
                    completed_at TEXT,
                    status TEXT NOT NULL,
                    note TEXT NOT NULL DEFAULT ''
                )
                """.trimIndent(),
            )
            sql.execute(
                """
                CREATE TABLE session_exercises (
                    id TEXT PRIMARY KEY NOT NULL,
                    session_id TEXT NOT NULL,
                    position INTEGER NOT NULL,
                    planned_exercise_id TEXT NOT NULL,
                    planned_exercise_name TEXT NOT NULL,
                    planned_set_count INTEGER NOT NULL,
                    planned_rep_count INTEGER NOT NULL,
                    planned_weight_lb REAL NOT NULL,
                    performed_exercise_id TEXT NOT NULL,
                    performed_exercise_name TEXT NOT NULL,
                    performed_set_count INTEGER NOT NULL,
                    performed_rep_count INTEGER NOT NULL,
                    performed_weight_lb REAL NOT NULL,
                    performed_increase_lb REAL NOT NULL,
                    performed_decrease_lb REAL NOT NULL,
                    outcome TEXT,
                    note TEXT NOT NULL DEFAULT ''
                )
                """.trimIndent(),
            )
            sql.execute(
                "INSERT INTO workout_sessions (id, workout_id, workout_name, local_date, started_at, completed_at, status, note) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                listOf("session-1", "workout-1", "Push Day", "2026-09-17", "2026-09-17T12:00:00Z", "2026-09-17T13:00:00Z", "COMPLETED", "Finished"),
            )
            sql.execute(
                "INSERT INTO exercises (id, name, set_count, rep_count, current_weight_lb, increase_lb, decrease_lb, archived) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                listOf("exercise-1", "Bench Press", 3, 5, 100.0, 5.0, 2.5, 0),
            )
            sql.execute(
                "INSERT INTO session_exercises (id, session_id, position, planned_exercise_id, planned_exercise_name, planned_set_count, planned_rep_count, planned_weight_lb, performed_exercise_id, performed_exercise_name, performed_set_count, performed_rep_count, performed_weight_lb, performed_increase_lb, performed_decrease_lb, outcome, note) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                listOf("session-exercise-1", "session-1", 0, "exercise-1", "Bench Press", 3, 5, 100.0, "exercise-1", "Bench Press", 3, 5, 100.0, 5.0, 2.5, "COMPLETED", "Strong session"),
            )

            if (fromVersion == 2) {
                DatabaseSchema.migrationStatements(1, 2).forEach(sql::execute)
                assertEquals("2", sql.query("SELECT version FROM workoutapp_schema").single()["version"].toString())
                sql.execute("UPDATE exercises SET target_type = 'TIME', duration_seconds = 40")
                sql.execute("""
                    UPDATE session_exercises SET planned_target_type = 'TIME', planned_duration_seconds = 35,
                        performed_target_type = 'TIME', performed_duration_seconds = 35
                """.trimIndent())
            }
            if (fromVersion >= 3) {
                DatabaseSchema.migrationStatements(1, fromVersion).forEach(sql::execute)
                sql.execute("UPDATE exercises SET max_rep_count = 8, target_side = 'PER_SIDE'")
                sql.execute("""
                    UPDATE session_exercises SET planned_max_rep_count = 8, performed_max_rep_count = 8,
                        planned_target_side = 'PER_SIDE', performed_target_side = 'PER_SIDE', upper_rep_target_reached = 1
                """.trimIndent())
            }
            if (fromVersion == 4) {
                sql.execute("UPDATE workout_sessions SET status = 'ACTIVE', completed_at = NULL")
            }
            if (fromVersion == 5) {
                sql.execute("UPDATE session_exercises SET keep_next_target_unchanged = 1")
            }
            if (!hasVersionMarker) sql.execute("DROP TABLE workoutapp_schema")

            val repository = SqlWorkoutRepository(sql)
            DatabaseSchemaManager.ensureLatest(sql)
            assertEquals(DatabaseSchema.CURRENT_VERSION.toString(), sql.query("SELECT version FROM workoutapp_schema").single()["version"].toString())
            val exercise = repository.getExercise("exercise-1")!!
            val sessionExercise = repository.querySessionExercise("session-exercise-1")

            assertEquals("Bench Press", exercise.name)
            assertEquals(100.0, exercise.currentWeightLb)
            val type = if (fromVersion == 2) ExerciseTargetType.TIME else ExerciseTargetType.REPS
            assertEquals(type, exercise.targetType)
            assertEquals(if (fromVersion == 2) 40 else 60, exercise.durationSeconds)
            assertEquals(5, exercise.repCount)
            val expectedSide = if (fromVersion >= 3) TargetSide.PER_SIDE else TargetSide.BILATERAL
            val expectedMaximum = if (fromVersion >= 3) 8 else null
            assertEquals(expectedSide, exercise.targetSide)
            assertEquals(expectedMaximum, exercise.maxRepCount)
            assertNull(exercise.movementLadder)
            assertNull(exercise.progression)
            assertEquals("Strong session", sessionExercise.note)
            assertEquals(type, sessionExercise.plannedTargetType)
            assertEquals(type, sessionExercise.performedTargetType)
            assertEquals(if (fromVersion == 2) 35 else 60, sessionExercise.performedDurationSeconds)
            assertEquals(5, sessionExercise.performedRepCount)
            assertFalse(sessionExercise.isAdHoc)
            assertEquals(expectedSide, sessionExercise.plannedTargetSide)
            assertEquals(expectedSide, sessionExercise.performedTargetSide)
            assertEquals(expectedMaximum, sessionExercise.plannedMaxRepCount)
            assertEquals(expectedMaximum, sessionExercise.performedMaxRepCount)
            assertEquals(if (fromVersion >= 3) true else null, sessionExercise.upperRepTargetReached)
            assertNull(sessionExercise.performedMovementLevel)
            assertNull(sessionExercise.performedProgression)
            assertEquals(fromVersion == 5, sessionExercise.keepNextTargetUnchanged)

            if (fromVersion == 4) {
                WorkoutApplication(repository).setKeepNextTargetUnchanged("session-1", sessionExercise.id, true)
                val resumedApp = WorkoutApplication(SqlWorkoutRepository(sql))
                val resumed = resumedApp.activeSession()!!
                assertEquals(sessionExercise.copy(keepNextTargetUnchanged = true), resumed.exercises.single())
                resumedApp.finishSession(resumed.id)
                assertEquals(exercise, repository.getExercise(exercise.id))
                assertTrue(resumedApp.history().single().exercises.single().keepNextTargetUnchanged)
            }
        }
    }

    private class TestSqlExecutor(private val connection: Connection) : SqlExecutor {
        override fun execute(sql: String, args: List<Any?>) {
            connection.prepareStatement(sql).use { statement ->
                statement.bind(args)
                statement.executeUpdate()
            }
        }

        override fun query(sql: String, args: List<Any?>): List<Map<String, Any?>> = connection.prepareStatement(sql).use { statement ->
            statement.bind(args)
            statement.executeQuery().use { resultSet ->
                val metadata = resultSet.metaData
                buildList {
                    while (resultSet.next()) {
                        add(buildMap {
                            for (index in 1..metadata.columnCount) {
                                put(metadata.getColumnLabel(index), resultSet.getObject(index))
                            }
                        })
                    }
                }
            }
        }

        override fun <T> transaction(block: () -> T): T = block()

        private fun PreparedStatement.bind(args: List<Any?>) {
            args.forEachIndexed { index, value -> setObject(index + 1, value) }
        }
    }
}

private fun SqlWorkoutRepository.querySessionExercise(id: String) = getSession("session-1")!!.exercises.single { it.id == id }
