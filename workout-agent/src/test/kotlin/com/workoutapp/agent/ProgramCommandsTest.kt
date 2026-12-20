package com.workoutapp.agent

import com.workoutapp.core.WorkoutApplication
import com.workoutapp.core.WorkoutException
import com.workoutapp.storage.SqlWorkoutRepository
import java.nio.file.Files
import java.sql.SQLException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProgramCommandsTest {
    @Test
    fun `portable progression retains every numeric dimension through the JSONL commands`() {
        val directory = Files.createTempDirectory("workoutapp-progression-test")
        try {
            val exported = JdbcSqlExecutor(directory.resolve("source.db")).use { executor ->
                val processor = JsonlCommandProcessor(WorkoutApplication(SqlWorkoutRepository(executor)))
                val examples = listOf(
                    """{"name":"Weighted press","reps":8,"progression":{"type":"weight","step":2.5,"cap":30}}""",
                    """{"name":"Side raise","reps":6,"maxReps":8,"targetSide":"PER_SIDE","progression":{"type":"reps","step":1,"cap":12}}""",
                    """{"name":"Static hold","targetType":"TIME","seconds":20,"progression":{"type":"hold_duration","step":5,"cap":30}}""",
                    """{"name":"Box squat","reps":6,"progression":{"type":"sets","step":1}}""",
                )
                for (example in examples) {
                    val command = Json.parseToJsonElement(example).jsonObject
                    val result = processor.execute(buildJsonObject {
                        put("op", "create_exercise")
                        put("sets", 2)
                        put("weightLb", 0)
                        put("increaseLb", 0)
                        put("decreaseLb", 0)
                        command.forEach { (key, value) -> put(key, value) }
                    }).getValue("result").jsonObject
                    assertEquals(
                        command.getValue("progression").jsonObject.getValue("type"),
                        result.getValue("progression").jsonObject.getValue("type"),
                    )
                }
                processor.result("export_program").jsonObject
            }
            JdbcSqlExecutor(directory.resolve("import.db")).use { executor ->
                val processor = JsonlCommandProcessor(WorkoutApplication(SqlWorkoutRepository(executor)))
                val preview = processor.result("preview_program", exported).jsonObject
                assertTrue(preview.getValue("problems").jsonArray.isEmpty())
                processor.result("import_program", exported)
                assertEquals(exported, processor.result("export_program"))
                assertTrue(processor.result("history").jsonArray.isEmpty())
            }
            JdbcSqlExecutor(directory.resolve("import.db")).use { executor ->
                val processor = JsonlCommandProcessor(WorkoutApplication(SqlWorkoutRepository(executor)))
                assertEquals(exported, processor.result("export_program"))
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun `preview resolves collisions and the imported program survives restart without touching history`() {
        val directory = Files.createTempDirectory("workoutapp-program-test")
        try {
            val database = directory.resolve("workout.db")
            val initialHistory: String
            val savedProgram: JsonObject
            JdbcSqlExecutor(database).use { executor ->
                val application = WorkoutApplication(SqlWorkoutRepository(executor))
                val existing = application.createExercise("Step-up", 2, 10, 5.0, 2.5, 1.0)
                val routine = application.createWorkout("Existing routine")
                application.addExerciseToWorkout(routine.id, existing.id)
                application.assignWorkoutToDays(routine.id, setOf(java.time.DayOfWeek.MONDAY))
                val session = application.startSession(routine.id)
                application.recordExerciseOutcome(session.id, existing.id, com.workoutapp.core.ExerciseOutcome.NOT_COMPLETED)
                application.finishSession(session.id, "Generic session note")
                val archived = application.createExercise("Retired exercise", 1, 1, 0.0, 0.0, 0.0)
                application.archiveExercise(archived.id)

                val processor = JsonlCommandProcessor(application)
                initialHistory = processor.result("history").toString()
                val initial = processor.result("state")
                val collision = processor.result("preview_program", sample).jsonObject
                assertEquals("duplicate_exercise", collision.getValue("problems").jsonArray.single().jsonObject.getValue("code").jsonPrimitive.content)
                assertTrue(collision.getValue("exercises").jsonArray.first().jsonObject.getValue("differences").jsonArray.isNotEmpty())
                assertEquals(initial, processor.result("state"))

                val actions = Json.parseToJsonElement("""
                    {"step":{"type":"reuse","exerciseId":"${existing.id}"}}
                """).jsonObject
                val reviewed = processor.result("preview_program", sample, actions).jsonObject
                assertTrue(reviewed.getValue("problems").jsonArray.isEmpty())
                assertEquals(1, reviewed.getValue("scheduleOverlaps").jsonArray.size)
                assertEquals("program_schedule_overlap", assertFailsWith<WorkoutException> {
                    processor.result("import_program", sample, actions)
                }.code)
                assertEquals(initial, processor.result("state"))

                val imported = processor.result("import_program", sample, actions, allowOverlap = true).jsonObject
                assertEquals(1, imported.getValue("newExerciseCount").jsonPrimitive.int)
                assertEquals(1, imported.getValue("reusedExerciseCount").jsonPrimitive.int)
                assertEquals(2, imported.getValue("workoutCount").jsonPrimitive.int)
                assertEquals(initialHistory, processor.result("history").toString())

                savedProgram = processor.result("export_program").jsonObject
                listOf("Generic session note", "Retired exercise", existing.id, routine.id, session.id).forEach {
                    assertFalse(it in savedProgram.toString())
                }
                assertEquals(listOf("Box hold", "Step-up"), savedProgram.getValue("exercises").jsonArray
                    .map { it.jsonObject.getValue("name").jsonPrimitive.content })
            }
            JdbcSqlExecutor(database).use { executor ->
                val processor = JsonlCommandProcessor(WorkoutApplication(SqlWorkoutRepository(executor)))
                assertEquals(initialHistory, processor.result("history").toString())
                assertEquals(savedProgram, processor.result("export_program"))
                val monday = processor.execute(Json.parseToJsonElement("""{"op":"today","day":"MONDAY"}""").jsonObject)
                assertEquals(2, monday.getValue("result").jsonArray.size)
            }
            JdbcSqlExecutor(directory.resolve("fresh.db")).use { executor ->
                val processor = JsonlCommandProcessor(WorkoutApplication(SqlWorkoutRepository(executor)))
                processor.result("import_program", savedProgram, allowOverlap = true)
                assertEquals(savedProgram, processor.result("export_program"))
                assertTrue(processor.result("history").jsonArray.isEmpty())
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun `a late SQLite error rolls back every row in the program`() {
        val directory = Files.createTempDirectory("workoutapp-program-rollback-test")
        try {
            val database = directory.resolve("workout.db")
            val initial: kotlinx.serialization.json.JsonElement
            JdbcSqlExecutor(database).use { executor ->
                val application = WorkoutApplication(SqlWorkoutRepository(executor))
                application.createWorkout("Existing routine")
                val processor = JsonlCommandProcessor(application)
                initial = processor.result("state")
                executor.execute("""
                    CREATE TRIGGER fail_test_schedule BEFORE INSERT ON workout_schedule
                    WHEN NEW.weekday = 5
                    BEGIN SELECT RAISE(ABORT, 'test write failure'); END
                """.trimIndent())
                val preview = processor.result("preview_program", sample).jsonObject
                assertTrue(preview.getValue("problems").jsonArray.isEmpty())
                assertFailsWith<SQLException> { processor.result("import_program", sample) }
                assertEquals(initial, processor.result("state"))
            }
            JdbcSqlExecutor(database).use { executor ->
                val processor = JsonlCommandProcessor(WorkoutApplication(SqlWorkoutRepository(executor)))
                assertEquals(initial, processor.result("state"))
                executor.execute("DROP TRIGGER fail_test_schedule")
                processor.result("import_program", sample)
                assertEquals(2, processor.result("list_exercises").jsonArray.size)
                assertEquals(3, processor.result("list_workouts").jsonArray.size)
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun `rep ranges and per-side holds survive preview import and portable round trip`() {
        val directory = Files.createTempDirectory("workoutapp-target-round-trip")
        try {
            val mixed = Json.parseToJsonElement(sample.toString()
                .replace(""""type":"reps","reps":12""", """"type":"rep_range","minReps":8,"maxReps":12,"side":"PER_SIDE"""")
                .replace(""""type":"time","seconds":40""", """"type":"time","seconds":40,"side":"PER_SIDE""""))
                .jsonObject
            val exported = JdbcSqlExecutor(directory.resolve("source.db")).use { executor ->
                val agent = JsonlCommandProcessor(WorkoutApplication(SqlWorkoutRepository(executor)))
                val invalid = Json.parseToJsonElement(mixed.toString().replace(""""minReps":8""", """"minReps":"8"""")).jsonObject
                assertEquals("invalid_program", assertFailsWith<WorkoutException> {
                    agent.result("preview_program", invalid)
                }.code)
                val preview = agent.result("preview_program", mixed).jsonObject
                assertTrue(preview.getValue("problems").jsonArray.isEmpty())
                assertTrue(agent.result("list_exercises").jsonArray.isEmpty())
                agent.result("import_program", mixed)
                agent.result("export_program").jsonObject
            }
            JdbcSqlExecutor(directory.resolve("fresh.db")).use { executor ->
                val agent = JsonlCommandProcessor(WorkoutApplication(SqlWorkoutRepository(executor)))
                agent.result("import_program", exported)
                assertEquals(exported, agent.result("export_program"))
                val workouts = agent.result("list_workouts").jsonArray
                val workoutId = workouts.first().jsonObject.getValue("id").jsonPrimitive.content
                val response = agent.execute(Json.parseToJsonElement("""
                    {"op":"start_session","workoutId":"$workoutId","date":"2026-01-01"}
                """).jsonObject)
                val exercises = response.getValue("result").jsonObject.getValue("exercises").jsonArray.map { it.jsonObject }
                assertEquals(listOf("PER_SIDE", "PER_SIDE"), exercises.map { it.getValue("performedTargetSide").jsonPrimitive.content })
                assertEquals(40, exercises.first().getValue("performedSeconds").jsonPrimitive.int)
                assertEquals(8, exercises.last().getValue("performedReps").jsonPrimitive.int)
                assertEquals(12, exercises.last().getValue("performedMaxReps").jsonPrimitive.int)
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    private fun JsonlCommandProcessor.result(
        operation: String,
        program: JsonObject? = null,
        actions: JsonObject? = null,
        allowOverlap: Boolean = false,
    ) = execute(buildJsonObject {
        put("op", operation)
        program?.let { put("program", it) }
        actions?.let { put("exerciseActions", it) }
        if (allowOverlap) put("allowScheduleOverlap", true)
    }).also { assertTrue(it.getValue("ok").jsonPrimitive.boolean) }.getValue("result")

    private val sample = Json.parseToJsonElement("""
        {
          "version":1,
          "exercises":[
            {"key":"step","name":"Step-up","sets":3,"target":{"type":"reps","reps":12},"startingWeightLb":10,"increaseLb":2.5,"decreaseLb":1},
            {"key":"hold","name":"Box hold","sets":2,"target":{"type":"time","seconds":40},"startingWeightLb":0,"increaseLb":0,"decreaseLb":0}
          ],
          "workouts":[
            {"name":"Session A","exerciseKeys":["hold","step"],"days":["MONDAY"]},
            {"name":"Session B","exerciseKeys":["step","hold"],"days":["FRIDAY"]}
          ]
        }
    """).jsonObject
}
