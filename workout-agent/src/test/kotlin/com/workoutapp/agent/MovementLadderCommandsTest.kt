package com.workoutapp.agent

import com.workoutapp.core.WorkoutApplication
import com.workoutapp.core.WorkoutException
import com.workoutapp.storage.SqlWorkoutRepository
import java.nio.file.Files
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MovementLadderCommandsTest {
    @Test
    fun `commands preserve movement state and history across database reopen and program transfer`() {
        val directory = Files.createTempDirectory("movement-ladder-test")
        try {
            val path = directory.resolve("workout.db")
            val history: JsonElement
            val program: JsonElement
            JdbcSqlExecutor(path).use { executor ->
                val agent = JsonlCommandProcessor(WorkoutApplication(SqlWorkoutRepository(executor)))
                fun exercise(name: String) = agent.run("""
                    {"op":"create_exercise","name":"$name","sets":3,"reps":8,"weightLb":0,"increaseLb":2,"decreaseLb":1}
                """).field("id")
                val owner = exercise("Movement progression")
                val first = exercise("Assisted hold")
                val second = exercise("Freestanding hold")
                val workout = agent.run("""{"op":"create_workout","name":"Generic workout"}""").field("id")
                agent.run("""{"op":"add_exercise","workoutId":"$workout","exerciseId":"$owner"}""")
                agent.run("""
                    {"op":"set_movement_ladder","id":"$owner","rungs":[
                        {"exerciseId":"$first","sets":2,"target":{"type":"rep_range","minReps":6,"maxReps":8}},
                        {"exerciseId":"$second","sets":3,"target":{"type":"time","seconds":25}}
                    ]}
                """)

                fun start() = agent.run("""{"op":"start_session","workoutId":"$workout","date":"2026-12-01"}""")
                fun mark(session: JsonElement, extra: String) = agent.run("""
                    {"op":"mark_exercise","sessionId":"${session.field("id")}","plannedExerciseId":"$owner",$extra}
                """).entry()
                fun finish(session: JsonElement, confirm: Boolean): JsonElement {
                    val ids = if (confirm) """["${session.entry().field("id")}"]""" else "[]"
                    return agent.run("""{"op":"finish_session","sessionId":"${session.field("id")}","advanceMovementEntryIds":$ids}""")
                }

                val partial = start()
                assertFalse(mark(partial, """"outcome":"COMPLETED","upperRepTargetReached":false""").flag("canAdvanceMovement"))
                assertEquals("movement_not_ready", assertFailsWith<WorkoutException> { finish(partial, true) }.code)
                finish(partial, false)

                val tooHard = start()
                assertFalse(mark(tooHard, """"outcome":"TOO_HARD"""").flag("canAdvanceMovement"))
                finish(tooHard, false)

                val completed = start()
                assertEquals("Assisted hold", completed.entry().field("performedExerciseName"))
                assertTrue(mark(completed, """"outcome":"COMPLETED","upperRepTargetReached":true""").flag("canAdvanceMovement"))
                finish(completed, true)
                assertEquals(finish(completed, true), finish(completed, true))

                val easier = start()
                assertEquals("Freestanding hold", easier.entry().field("performedExerciseName"))
                assertEquals("25", easier.entry().field("performedSeconds"))
                assertEquals("Final rung", easier.entry().field("movementAdvancementCriteria"))
                val regressed = agent.run("""
                    {"op":"select_easier_session_movement","sessionId":"${easier.field("id")}",
                    "sessionExerciseId":"${easier.entry().field("id")}","rung":0}
                """).entry()
                assertEquals(first, regressed.field("performedExerciseId"))
                assertFalse(mark(easier, """"outcome":"COMPLETED","upperRepTargetReached":true""").flag("canAdvanceMovement"))
                finish(easier, false)

                val final = start()
                assertFalse(mark(final, """"outcome":"COMPLETED"""").flag("canAdvanceMovement"))
                finish(final, false)
                program = agent.run("""{"op":"export_program"}""")
                val levels = agent.run("""{"op":"list_exercises"}""").jsonArray.single { it.field("id") == owner }
                assertEquals(1, levels.jsonObject.getValue("movementLadder").jsonObject.getValue("currentRung").jsonPrimitive.int)
                agent.run("""{"op":"select_easier_movement","id":"$owner","rung":0}""")
                history = agent.run("""{"op":"history"}""")
                assertTrue(history.jsonArray.any {
                    it.entry().field("performedExerciseName") == "Freestanding hold" &&
                        it.entry().jsonObject.getValue("performedMovementLevel").field("rung") == "1"
                })
            }
            JdbcSqlExecutor(path).use { executor ->
                val reopened = JsonlCommandProcessor(WorkoutApplication(SqlWorkoutRepository(executor)))
                assertEquals(history, reopened.run("""{"op":"history"}"""))
                val owner = reopened.run("""{"op":"list_exercises"}""").jsonArray.single { it.field("name") == "Movement progression" }
                assertEquals("0", owner.jsonObject.getValue("movementLadder").field("currentRung"))
            }
            JdbcSqlExecutor(directory.resolve("fresh.db")).use { executor ->
                val fresh = JsonlCommandProcessor(WorkoutApplication(SqlWorkoutRepository(executor)))
                fresh.run("""{"op":"import_program","program":$program}""")
                assertEquals(program, fresh.run("""{"op":"export_program"}"""))
                assertTrue(fresh.run("""{"op":"history"}""").jsonArray.isEmpty())
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    private fun JsonlCommandProcessor.run(input: String) =
        execute(Json.parseToJsonElement(input).jsonObject).getValue("result")

    private fun JsonElement.field(name: String) = jsonObject.getValue(name).jsonPrimitive.content

    private fun JsonElement.flag(name: String) = jsonObject.getValue(name).jsonPrimitive.boolean

    private fun JsonElement.entry() = jsonObject.getValue("exercises").jsonArray.single()
}
