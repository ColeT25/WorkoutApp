package com.workoutapp.core

import java.time.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class TestIds : IdGenerator {
    private var next = 0
    override fun nextId(): String = "id-${next++}"
}

private class TestClock : WorkoutClock {
    override fun now(): String = "2026-09-17T12:00:00Z"
    override fun today(): String = "2026-09-17"
}

private class InMemoryWorkoutRepository : WorkoutRepository {
    val exercises = linkedMapOf<String, Exercise>()
    val workouts = linkedMapOf<String, Workout>()
    val sessions = linkedMapOf<String, WorkoutSession>()

    override fun <T> transaction(block: () -> T): T = block()
    override fun getExercise(id: String): Exercise? = exercises[id]
    override fun listExercises(includeArchived: Boolean): List<Exercise> = exercises.values.filter { includeArchived || !it.archived }
    override fun insertExercise(exercise: Exercise) { exercises[exercise.id] = exercise }
    override fun updateExercise(exercise: Exercise) { exercises[exercise.id] = exercise }
    override fun getWorkout(id: String): Workout? = workouts[id]
    override fun listWorkouts(includeArchived: Boolean): List<Workout> = workouts.values.filter { includeArchived || !it.archived }
    override fun insertWorkout(workout: Workout) { workouts[workout.id] = workout }
    override fun updateWorkout(workout: Workout) { workouts[workout.id] = workout }
    override fun updateWorkoutExercises(workoutId: String, exercises: List<WorkoutExerciseRef>) { workouts[workoutId] = workouts.getValue(workoutId).copy(exercises = exercises) }
    override fun updateWorkoutSchedule(workoutId: String, days: Set<DayOfWeek>) { workouts[workoutId] = workouts.getValue(workoutId).copy(scheduledDays = days) }
    override fun insertSession(session: WorkoutSession) { sessions[session.id] = session }
    override fun getSession(id: String): WorkoutSession? = sessions[id]
    override fun updateSession(session: WorkoutSession) { sessions[session.id] = session }
    override fun listSessions(): List<WorkoutSession> = sessions.values.toList()
}

class WorkoutApplicationTest {
    private val repository = InMemoryWorkoutRepository()
    private val app = WorkoutApplication(repository, TestClock(), TestIds())

    @Test
    fun `configured progression changes one plan dimension and honors caps and outcomes`() {
        val weight = app.createExercise("Weighted press", 2, 8, 10.0, 0.0, 2.5, progression = Progression.Weight(5.0, 12.0))
        val fixed = app.createExercise("Step-up", 2, 8, 0.0, 0.0, 0.0, progression = Progression.Reps(3, 10))
        val ranged = app.createExercise(
            "Side raise", 2, 6, 5.0, 0.0, 0.0, maxRepCount = 8,
            targetSide = TargetSide.PER_SIDE, progression = Progression.Reps(3, 9),
        )
        val hold = app.createExercise(
            "Side hold", 2, 1, 0.0, 0.0, 0.0,
            targetType = ExerciseTargetType.TIME, durationSeconds = 20,
            targetSide = TargetSide.PER_SIDE, progression = Progression.HoldDuration(10, 25),
        )
        val sets = app.createExercise("Box squat", 2, 6, 15.0, 0.0, 0.0, progression = Progression.Sets(2, 3))
        val workout = app.createWorkout("Generic circuit")
        listOf(weight, fixed, ranged, hold, sets).forEach { app.addExerciseToWorkout(workout.id, it.id) }

        val first = app.startSession(workout.id)
        app.recordExerciseOutcome(first.id, ranged.id, ExerciseOutcome.COMPLETED, upperRepTargetReached = false)
        app.recordExerciseOutcome(first.id, hold.id, ExerciseOutcome.TOO_HARD)
        listOf(weight, fixed, sets).forEach { app.recordExerciseOutcome(first.id, it.id, ExerciseOutcome.COMPLETED) }
        val completed = app.finishSession(first.id)
        assertEquals(completed, app.finishSession(first.id))
        assertEquals(weight.copy(currentWeightLb = 12.0), repository.getExercise(weight.id))
        assertEquals(fixed.copy(repCount = 10), repository.getExercise(fixed.id))
        assertEquals(ranged, repository.getExercise(ranged.id))
        assertEquals(hold, repository.getExercise(hold.id))
        assertEquals(sets.copy(setCount = 3), repository.getExercise(sets.id))

        val second = app.startSession(workout.id)
        app.recordExerciseOutcome(second.id, ranged.id, ExerciseOutcome.COMPLETED, upperRepTargetReached = true)
        app.recordExerciseOutcome(second.id, weight.id, ExerciseOutcome.TOO_HARD)
        listOf(fixed, hold, sets).forEach { app.recordExerciseOutcome(second.id, it.id, ExerciseOutcome.COMPLETED) }
        app.finishSession(second.id)
        assertEquals(weight.copy(currentWeightLb = 9.5), repository.getExercise(weight.id))
        assertEquals(fixed.copy(repCount = 10), repository.getExercise(fixed.id))
        assertEquals(ranged.copy(repCount = 7, maxRepCount = 9), repository.getExercise(ranged.id))
        assertEquals(hold.copy(durationSeconds = 25), repository.getExercise(hold.id))
        assertEquals(sets.copy(setCount = 3), repository.getExercise(sets.id))
        assertEquals(completed, app.history().single { it.id == first.id })
        assertEquals(6, app.getSession(second.id)?.exercises?.single { it.plannedExerciseId == ranged.id }?.performedRepCount)
    }

    @Test
    fun `temporary targets and the workout override preserve the saved configuration and history`() {
        val exercise = app.createExercise("Box squat", 2, 6, 10.0, 0.0, 0.0, progression = Progression.Sets(1))
        val workout = app.createWorkout("Generic circuit")
        app.addExerciseToWorkout(workout.id, exercise.id)

        fun logWorkout(keep: Boolean): WorkoutSession {
            val session = app.startSession(workout.id)
            val entry = session.exercises.single()
            app.updateSessionExercise(session.id, entry.id, entry.performedExercise().copy(setCount = 1))
            app.setKeepNextTargetUnchanged(session.id, entry.id, keep)
            return app.recordExerciseOutcome(session.id, exercise.id, ExerciseOutcome.COMPLETED)
        }

        val cancelled = app.cancelSession(logWorkout(keep = false).id)
        assertEquals(cancelled, app.finishSession(cancelled.id))
        assertEquals(exercise, repository.getExercise(exercise.id))
        assertTrue(app.history().isEmpty())

        val kept = app.finishSession(logWorkout(keep = true).id)
        assertEquals(exercise, repository.getExercise(exercise.id))
        assertTrue(kept.exercises.single().keepNextTargetUnchanged)

        val finished = app.finishSession(logWorkout(keep = false).id)
        assertEquals(exercise.copy(setCount = 3), repository.getExercise(exercise.id))
        val entry = finished.exercises.single()
        assertEquals(2, entry.plannedSetCount)
        assertEquals(1, entry.performedSetCount)
        assertEquals(Progression.Sets(1), entry.performedProgression)
        assertEquals(finished, app.finishSession(finished.id))
        assertEquals(3, repository.getExercise(exercise.id)?.setCount)

        val active = logWorkout(keep = false)
        app.updateExercise(exercise.id, exercise.name, 3, 6, 10.0, 0.0, 0.0, progression = Progression.Reps(1))
        app.finishSession(active.id)
        assertEquals(exercise.copy(setCount = 3, progression = Progression.Reps(1)), repository.getExercise(exercise.id))
    }

    @Test
    fun `invalid progression dimensions steps and caps are rejected`() {
        val invalid = listOf(
            Progression.Weight(-1.0), Progression.Weight(Double.POSITIVE_INFINITY), Progression.Weight(1.0, Double.NaN),
            Progression.Weight(1.0, 9.0), Progression.Reps(0), Progression.Reps(1, 7),
            Progression.Sets(1, 1), Progression.HoldDuration(1),
        )
        for (rule in invalid) {
            assertEquals("invalid_progression", assertFailsWith<WorkoutException> {
                app.createExercise("Generic exercise", 2, 6, 10.0, 0.0, 0.0, maxRepCount = 8, progression = rule)
            }.code)
        }
        assertEquals("invalid_progression", assertFailsWith<WorkoutException> {
            app.createExercise(
                "Generic hold", 2, 1, 0.0, 0.0, 0.0,
                targetType = ExerciseTargetType.TIME, progression = Progression.Reps(1),
            )
        }.code)
        val conflicting = programExercise().copy(increaseLb = 1.0, progression = Progression.Sets(1))
        val withLadder = conflicting.copy(increaseLb = 0.0, decreaseLb = 0.0, movementLadder = ProgramMovementLadder(emptyList()))
        for (candidate in listOf(conflicting, withLadder)) {
            val program = WorkoutProgram(PROGRAM_VERSION, listOf(candidate), emptyList())
            assertTrue(app.programs.preview(program).problems.any { it.code == "invalid_progression" })
            assertEquals("invalid_progression", assertFailsWith<WorkoutException> { app.programs.importProgram(program) }.code)
        }
        assertTrue(app.listExercises().isEmpty())
    }

    @Test
    fun `program JSON retains fixed targets and requires a supported version`() {
        val program = WorkoutProgram(
            version = 1,
            exercises = listOf(programExercise(), programExercise("hold", "Box hold", ProgramTarget.Time(45))),
            workouts = listOf(ProgramWorkout("Basics", listOf("hold", "step"), listOf("MONDAY", "FRIDAY"))),
        )
        val json = ProgramJson.encode(program)
        assertEquals(program, ProgramJson.decode(json))
        assertEquals("invalid_program", assertFailsWith<WorkoutException> {
            ProgramJson.decode(json.replace("\"sets\": 2", "\"sets\": \"2\""))
        }.code)
        assertEquals("unsupported_program_version", assertFailsWith<WorkoutException> {
            ProgramJson.decode("""{"version":2,"differentSchema":true}""")
        }.code)
        assertEquals("invalid_program", assertFailsWith<WorkoutException> {
            ProgramJson.decode(json.replace("\"reps\"", "\"range\""))
        }.code)
        assertEquals("invalid_program", assertFailsWith<WorkoutException> {
            ProgramJson.decode("""{"version":"1","exercises":[],"workouts":[]}""")
        }.code)
    }

    @Test
    fun `preview reconciles exact matches and reports fields before an explicit mapping`() {
        val current = app.createExercise("Step-up", 2, 10, 5.0, 2.5, 1.0)
        val matching = programExercise()
        val different = matching.copy(sets = 3, target = ProgramTarget.Time(45), startingWeightLb = 0.0)
        val program = WorkoutProgram(1, listOf(matching), listOf(ProgramWorkout("Basics", listOf("step"), emptyList())))

        val exact = app.programs.preview(program)
        assertEquals(current, exact.exercises.single().reusedExercise)
        assertTrue(exact.exercises.single().differences.isEmpty())
        val changed = program.copy(exercises = listOf(different))
        val preview = app.programs.preview(changed)
        assertEquals("duplicate_exercise", preview.problems.single().code)
        assertEquals(listOf("Sets", "Target", "Weight (lb)"), preview.exercises.single().differences.map { it.field })
        assertEquals(ProgramFieldDifference("Target", "45 sec", "10 reps"), preview.exercises.single().differences[1])
        assertEquals(listOf(current), app.listExercises())
        assertTrue(app.listWorkouts().isEmpty())

        val actions = mapOf("step" to ProgramExerciseAction.Reuse(current.id))
        val mapped = app.programs.preview(changed, actions)
        assertTrue(mapped.problems.isEmpty())
        assertEquals(current, mapped.exercises.single().reusedExercise)
        assertEquals(1, app.programs.importProgram(changed, actions, reviewed = mapped).reusedExerciseCount)
        assertEquals(listOf(current), app.listExercises())
        assertEquals(listOf(WorkoutExerciseRef(current.id, 0)), app.listWorkouts().single().exercises)
    }

    @Test
    fun `explicit separate copy never falls back to exact reuse`() {
        val existing = app.createExercise("Step-up", 2, 10, 5.0, 2.5, 1.0)
        val program = WorkoutProgram(1, listOf(programExercise()), emptyList())
        val separate = setOf("step")

        val blocked = app.programs.preview(program, createSeparately = separate)
        assertEquals("duplicate_exercise", blocked.problems.single().code)
        assertEquals("step", blocked.problems.single().exerciseKey)
        assertNull(blocked.exercises.single().reusedExercise)
        assertFailsWith<WorkoutException> { app.programs.importProgram(program, createSeparately = separate) }
        assertEquals(listOf(existing), app.listExercises())

        val renamed = program.copy(exercises = listOf(program.exercises.single().copy(name = "Step-up (imported)")))
        val preview = app.programs.preview(renamed, createSeparately = separate)
        assertTrue(preview.problems.isEmpty())
        app.programs.importProgram(renamed, reviewed = preview, createSeparately = separate)
        assertEquals(listOf("Step-up", "Step-up (imported)"), app.listExercises().map { it.name })
    }

    @Test
    fun `draft edits and skips are revalidated and no preview writes rows`() {
        val existingExercise = app.createExercise("Step-up", 2, 10, 5.0, 2.5, 1.0)
        val existingWorkout = app.createWorkout("Basics")
        val program = WorkoutProgram(
            1,
            listOf(programExercise().copy(sets = 3), programExercise("unused", "Box hold", ProgramTarget.Time(25))),
            listOf(ProgramWorkout("  basics  ", listOf("step", "unused"), listOf("TUESDAY"))),
        )
        val actions = mapOf("unused" to ProgramExerciseAction.Skip)
        assertEquals(
            setOf("duplicate_exercise", "duplicate_workout", "program_reference"),
            app.programs.preview(program, actions).problems.map { it.code }.toSet(),
        )
        assertEquals(listOf(existingExercise), app.listExercises())
        assertEquals(listOf(existingWorkout), app.listWorkouts())

        val edited = program.copy(
            exercises = listOf(program.exercises[0].copy(name = " Slow step-up ", target = ProgramTarget.Time(30), startingWeightLb = 7.5), program.exercises[1]),
            workouts = listOf(ProgramWorkout("Basics B", listOf("step"), listOf("WEDNESDAY"))),
        )
        val preview = app.programs.preview(edited, actions)
        assertTrue(preview.problems.isEmpty())
        assertEquals(listOf(existingExercise), app.listExercises())
        assertEquals(listOf(existingWorkout), app.listWorkouts())
        app.programs.importProgram(edited, actions, reviewed = preview)
        val created = app.listExercises().last()
        assertEquals("Slow step-up", created.name)
        assertEquals(ExerciseTargetType.TIME, created.targetType)
        assertEquals(30, created.durationSeconds)
        assertEquals(7.5, created.currentWeightLb)
        assertEquals(setOf(DayOfWeek.WEDNESDAY), app.listWorkouts().last().scheduledDays)
    }

    @Test
    fun `validate effective membership and confirm shared weekdays without replacing schedules`() {
        val local = app.createExercise("Step-up", 2, 10, 5.0, 2.5, 1.0)
        val existingWorkout = app.createWorkout("Existing")
        app.assignWorkoutToDays(existingWorkout.id, setOf(DayOfWeek.MONDAY))
        val program = WorkoutProgram(
            1,
            listOf(programExercise(), programExercise("other", "Other step")),
            listOf(ProgramWorkout("New", listOf("step", "other"), listOf("MONDAY"))),
        )
        val actions = mapOf("other" to ProgramExerciseAction.Reuse(local.id))
        assertEquals("program_reference", app.programs.preview(program, actions).problems.single().code)

        val preview = app.programs.preview(program)
        assertEquals(listOf(ProgramScheduleOverlap(DayOfWeek.MONDAY, listOf("Existing"), listOf("New"))), preview.scheduleOverlaps)
        assertEquals("program_schedule_overlap", assertFailsWith<WorkoutException> {
            app.programs.importProgram(program, reviewed = preview)
        }.code)
        assertEquals(listOf(local), app.listExercises())
        assertEquals(listOf("Existing"), app.getTodayWorkouts(DayOfWeek.MONDAY).map { it.name })

        app.assignWorkoutToDays(existingWorkout.id, setOf(DayOfWeek.TUESDAY))
        assertEquals("program_preview_changed", assertFailsWith<WorkoutException> {
            app.programs.importProgram(program, allowScheduleOverlap = true, reviewed = preview)
        }.code)
        val overlapping = program.copy(workouts = listOf(ProgramWorkout("New", listOf("step", "other"), listOf("TUESDAY"))))
        app.programs.importProgram(overlapping, allowScheduleOverlap = true)
        assertEquals(listOf("Existing", "New"), app.getTodayWorkouts(DayOfWeek.TUESDAY).map { it.name })
        assertEquals(listOf(local.id, app.listExercises().last().id), app.listWorkouts().last().exercises.map { it.exerciseId })
    }

    @Test
    fun `invalid definitions and references block import without writes`() {
        val exercise = programExercise()
        val program = WorkoutProgram(
            1,
            listOf(exercise.copy(startingWeightLb = Double.POSITIVE_INFINITY)),
            listOf(ProgramWorkout("New", listOf("not-defined"), listOf("MONDAY", "MONDAY", "FUNDAY"))),
        )
        assertEquals(
            setOf("invalid_exercise", "program_reference", "program_schedule"),
            app.programs.preview(program).problems.map { it.code }.toSet(),
        )
        assertFailsWith<WorkoutException> { app.programs.importProgram(program) }
        assertFailsWith<WorkoutException> { app.programs.preview(program.copy(exercises = listOf(exercise, exercise))) }
        assertTrue(app.listExercises().isEmpty())
        assertTrue(app.listWorkouts().isEmpty())
    }

    @Test
    fun `rep ranges require positive increasing bounds and belong to rep targets`() {
        listOf(0 to 10, 8 to 7, 8 to 8).forEach { (min, max) ->
            val program = WorkoutProgram(1, listOf(programExercise(target = ProgramTarget.RepRange(min, max))), emptyList())
            assertEquals("invalid_exercise", app.programs.preview(program).problems.single().code)
            assertEquals("invalid_exercise", assertFailsWith<WorkoutException> {
                app.createExercise("Step-up", 2, min, 0.0, 0.0, 0.0, maxRepCount = max)
            }.code)
        }
        assertEquals("invalid_exercise", assertFailsWith<WorkoutException> {
            app.createExercise("Hold", 2, 1, 0.0, 0.0, 0.0, ExerciseTargetType.TIME, 30, maxRepCount = 12)
        }.code)
        val exercise = app.createExercise("Step-up", 2, 8, 0.0, 0.0, 0.0)
        assertFailsWith<WorkoutException> {
            app.updateExercise(exercise.id, exercise.name, 2, 8, 0.0, 0.0, 0.0, maxRepCount = 7)
        }
        assertEquals(exercise, app.listExercises().single())
    }

    @Test
    fun `matching a program compares both range bounds and target side`() {
        val exercise = app.createExercise("Step-up", 2, 8, 5.0, 2.5, 1.0, maxRepCount = 12, targetSide = TargetSide.PER_SIDE)
        val matching = WorkoutProgram(
            1, listOf(programExercise(target = ProgramTarget.RepRange(8, 12, TargetSide.PER_SIDE))), emptyList(),
        )
        assertEquals(exercise, app.programs.preview(matching).exercises.single().reusedExercise)
        listOf(ProgramTarget.RepRange(8, 10, TargetSide.PER_SIDE), ProgramTarget.RepRange(8, 12)).forEach { target ->
            val incoming = matching.copy(exercises = listOf(programExercise(target = target)))
            val preview = app.programs.preview(incoming)
            assertEquals("duplicate_exercise", preview.problems.single().code)
            assertEquals(null, preview.exercises.single().reusedExercise)
            assertEquals("Target", preview.exercises.single().differences.single().field)
        }
    }

    private fun programExercise(
        key: String = "step",
        name: String = "Step-up",
        target: ProgramTarget = ProgramTarget.Reps(10),
    ) = ProgramExercise(key, name, 2, target, 5.0, 2.5, 1.0)

    @Test
    fun `completed session increases shared exercise once`() {
        val exercise = app.createExercise("Bench Press", 3, 8, 135.0, 5.0, 5.0)
        val workout = app.createWorkout("Upper Body")
        app.addExerciseToWorkout(workout.id, exercise.id)
        app.assignWorkoutToDays(workout.id, setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY))

        val session = app.startSession(workout.id)
        app.recordExerciseOutcome(session.id, exercise.id, ExerciseOutcome.COMPLETED)
        app.finishSession(session.id)
        app.finishSession(session.id)

        assertEquals(140.0, repository.exercises.getValue(exercise.id).currentWeightLb)
        assertEquals(1, app.getTodayWorkouts(DayOfWeek.THURSDAY).size)
    }

    @Test
    fun `too hard decreases weight and not completed leaves it unchanged`() {
        val exercise = app.createExercise("Squat", 3, 5, 100.0, 5.0, 7.5)
        val workout = app.createWorkout("Lower Body")
        app.addExerciseToWorkout(workout.id, exercise.id)
        val hardSession = app.startSession(workout.id)
        app.recordExerciseOutcome(hardSession.id, exercise.id, ExerciseOutcome.TOO_HARD)
        app.finishSession(hardSession.id)
        assertEquals(92.5, repository.exercises.getValue(exercise.id).currentWeightLb)

        val skippedSession = app.startSession(workout.id)
        app.recordExerciseOutcome(skippedSession.id, exercise.id, ExerciseOutcome.NOT_COMPLETED)
        app.finishSession(skippedSession.id)
        assertEquals(92.5, repository.exercises.getValue(exercise.id).currentWeightLb)
    }

    @Test
    fun `holding next weight preserves both outcomes and only applies to this entry for one session`() {
        val press = app.createExercise("Press", 3, 5, 50.0, 5.0, 2.5)
        val squat = app.createExercise("Squat", 3, 8, 100.0, 5.0, 7.5)
        val row = app.createExercise("Row", 2, 10, 60.0, 5.0, 2.5)
        val workout = app.createWorkout("Full body")
        listOf(press, squat, row).forEach { app.addExerciseToWorkout(workout.id, it.id) }
        val plannedWorkout = repository.workouts.getValue(workout.id)
        val session = app.startSession(workout.id)
        val (pressEntry, squatEntry) = session.exercises
        app.updateSessionExercise(session.id, pressEntry.id, press.copy(currentWeightLb = 40.0))
        app.setKeepNextTargetUnchanged(session.id, pressEntry.id, true)
        app.recordExerciseOutcome(session.id, press.id, ExerciseOutcome.COMPLETED, note = "Performed 40 lb")
        app.recordExerciseOutcome(session.id, squat.id, ExerciseOutcome.TOO_HARD)
        app.recordExerciseOutcome(session.id, row.id, ExerciseOutcome.COMPLETED)
        val marked = app.setKeepNextTargetUnchanged(session.id, squatEntry.id, true)

        val finished = app.finishSession(session.id)
        assertEquals(SessionStatus.COMPLETED, finished.status)
        assertEquals(marked.exercises, finished.exercises)
        assertEquals(finished, app.history().single())
        assertEquals(finished, app.finishSession(session.id))
        assertEquals(40.0, finished.exercises.first().performedWeightLb)
        assertEquals(press, repository.exercises.getValue(press.id))
        assertEquals(squat, repository.exercises.getValue(squat.id))
        assertEquals(65.0, repository.exercises.getValue(row.id).currentWeightLb)
        assertEquals(plannedWorkout, repository.workouts.getValue(workout.id))
        assertFailsWith<WorkoutException> { app.setKeepNextTargetUnchanged(session.id, pressEntry.id, false) }

        val next = app.startSession(workout.id)
        assertTrue(next.exercises.none { it.keepNextTargetUnchanged })
        assertEquals(50.0, next.exercises.first().performedWeightLb)
        app.recordExerciseOutcome(next.id, press.id, ExerciseOutcome.COMPLETED)
        app.recordExerciseOutcome(next.id, squat.id, ExerciseOutcome.TOO_HARD)
        app.recordExerciseOutcome(next.id, row.id, ExerciseOutcome.NOT_COMPLETED)
        val nextSquat = next.exercises[1]
        app.setKeepNextTargetUnchanged(next.id, nextSquat.id, true)
        app.setKeepNextTargetUnchanged(next.id, nextSquat.id, false)
        app.finishSession(next.id)
        assertEquals(55.0, repository.exercises.getValue(press.id).currentWeightLb)
        assertEquals(92.5, repository.exercises.getValue(squat.id).currentWeightLb)
        assertEquals(65.0, repository.exercises.getValue(row.id).currentWeightLb)
    }

    @Test
    fun `substitution adjusts substitute and preserves planned exercise`() {
        val planned = app.createExercise("Barbell Row", 3, 8, 100.0, 5.0, 5.0)
        val substitute = app.createExercise("Cable Row", 3, 10, 60.0, 2.5, 2.5)
        val workout = app.createWorkout("Back")
        app.addExerciseToWorkout(workout.id, planned.id)
        val session = app.startSession(workout.id, substitutions = mapOf(planned.id to substitute.id))
        app.recordExerciseOutcome(session.id, planned.id, ExerciseOutcome.COMPLETED)
        app.finishSession(session.id)

        assertEquals(100.0, repository.exercises.getValue(planned.id).currentWeightLb)
        assertEquals(62.5, repository.exercises.getValue(substitute.id).currentWeightLb)
        assertEquals(substitute.id, app.history().single().exercises.single().performedExerciseId)
        assertEquals(planned.id, repository.workouts.getValue(workout.id).exercises.single().exerciseId)
    }

    @Test
    fun `weight cannot go below zero and all outcomes are required`() {
        val exercise = app.createExercise("Deadlift", 1, 1, 2.0, 0.0, 10.0)
        val workout = app.createWorkout("Test")
        app.addExerciseToWorkout(workout.id, exercise.id)
        val incomplete = app.startSession(workout.id)
        assertFailsWith<WorkoutException> { app.finishSession(incomplete.id) }
        app.recordExerciseOutcome(incomplete.id, exercise.id, ExerciseOutcome.TOO_HARD)
        app.finishSession(incomplete.id)
        assertEquals(0.0, repository.exercises.getValue(exercise.id).currentWeightLb)
    }

    @Test
    fun `exercise edits are allowed during active session but snapshots stay stable`() {
        val exercise = app.createExercise("Press", 3, 5, 50.0, 5.0, 2.5)
        val workout = app.createWorkout("Push")
        app.addExerciseToWorkout(workout.id, exercise.id)
        assertFailsWith<WorkoutException> { app.addExerciseToWorkout(workout.id, exercise.id) }
        val session = app.startSession(workout.id)
        assertTrue(session.status == SessionStatus.ACTIVE)
        assertFailsWith<WorkoutException> { app.updateWorkout(workout.id, "Renamed") }
        app.updateExercise(exercise.id, "Press edited", 4, 10, 55.0, 9.0, 8.0)

        val snapshot = app.getSession(session.id)!!.exercises.single()
        assertEquals("Press", snapshot.performedExerciseName)
        assertEquals(3, snapshot.performedSetCount)
        assertEquals(5, snapshot.performedRepCount)
        assertEquals(50.0, snapshot.performedWeightLb)
        assertEquals(5.0, snapshot.performedIncreaseLb)
        app.recordExerciseOutcome(session.id, exercise.id, ExerciseOutcome.COMPLETED)
        val completed = app.finishSession(session.id, "Saved at finish")
        assertEquals("Saved at finish", completed.note)
        assertEquals(60.0, repository.exercises.getValue(exercise.id).currentWeightLb)
    }

    @Test
    fun `only the unfinished performed entry can change and its result uses its own progression`() {
        val planned = app.createExercise("Press", 3, 5, 50.0, 5.0, 2.5)
        val substitute = app.createExercise("Hold", 1, 8, 20.0, 2.0, 1.0)
        val extra = app.createExercise("Row", 2, 8, 15.0, 1.0, 1.0)
        val workout = app.createWorkout("Strength")
        app.addExerciseToWorkout(workout.id, planned.id)
        val active = app.startSession(workout.id, substitutions = mapOf(planned.id to substitute.id))
        val added = app.addExerciseToSession(active.id, extra.id).exercises.last()
        app.updateSessionExercise(active.id, added.id, extra.copy(repCount = 12))
        val logged = app.recordExerciseOutcome(active.id, extra.id, ExerciseOutcome.NOT_COMPLETED, "Skipped").exercises.last()
        assertEquals(12, logged.performedRepCount)
        assertEquals("logged_exercise", assertFailsWith<WorkoutException> {
            app.updateSessionExercise(active.id, logged.id, extra)
        }.code)

        val entry = active.exercises.first()
        val hold = substitute.copy(
            targetType = ExerciseTargetType.TIME, durationSeconds = 30, targetSide = TargetSide.PER_SIDE,
            currentWeightLb = 10.0, decreaseLb = 4.0,
        )
        val updated = app.updateSessionExercise(active.id, entry.id, hold)
        assertEquals(logged, updated.exercises.last())
        assertEquals(hold, updated.exercises.first().performedExercise())
        assertEquals(planned.id, updated.exercises.first().plannedExerciseId)
        assertEquals(50.0, updated.exercises.first().plannedWeightLb)
        app.recordExerciseOutcome(active.id, planned.id, ExerciseOutcome.TOO_HARD)
        app.finishSession(active.id)
        assertEquals(planned, repository.exercises[planned.id])
        assertEquals(substitute.copy(currentWeightLb = 16.0), repository.exercises[substitute.id])
        assertEquals(extra, repository.exercises[extra.id])
        assertEquals("inactive_session", assertFailsWith<WorkoutException> {
            app.updateSessionExercise(active.id, entry.id, substitute)
        }.code)
    }

    @Test
    fun `stale or invalid session targets cannot change the session or plan`() {
        val exercise = app.createExercise("Row", 3, 8, 20.0, 2.5, 1.0)
        val workout = app.createWorkout("Strength")
        app.addExerciseToWorkout(workout.id, exercise.id)
        val session = app.startSession(workout.id)
        val entry = session.exercises.single()
        assertFailsWith<WorkoutException> { app.updateSessionExercise(session.id, "missing", exercise) }
        for (invalid in listOf(
            exercise.copy(id = "other"), exercise.copy(maxRepCount = 7),
            exercise.copy(currentWeightLb = Double.NaN), exercise.copy(durationSeconds = 0),
        )) {
            assertFailsWith<WorkoutException> { app.updateSessionExercise(session.id, entry.id, invalid) }
        }
        assertEquals(session, app.activeSession())
        app.updateSessionExercise(session.id, entry.id, exercise.copy(currentWeightLb = 15.0))
        app.cancelSession(session.id)
        assertEquals(exercise, app.listExercises().single())
        assertTrue(app.history().isEmpty())
    }

    @Test
    fun `cancelling active session applies no progression and clears active state`() {
        val exercise = app.createExercise("Cancel Press", 3, 5, 100.0, 5.0, 5.0)
        val workout = app.createWorkout("Cancel Test")
        app.addExerciseToWorkout(workout.id, exercise.id)
        val session = app.startSession(workout.id)

        val entry = session.exercises.single()
        app.recordExerciseOutcome(session.id, exercise.id, ExerciseOutcome.COMPLETED)
        app.setKeepNextTargetUnchanged(session.id, entry.id, true)
        val cancelled = app.cancelSession(session.id)

        assertEquals(SessionStatus.CANCELLED, cancelled.status)
        assertEquals(cancelled, app.finishSession(session.id))
        assertFailsWith<WorkoutException> { app.setKeepNextTargetUnchanged(session.id, entry.id, false) }
        assertEquals(null, app.activeSession())
        assertTrue(app.history().isEmpty())
        assertEquals(100.0, repository.exercises.getValue(exercise.id).currentWeightLb)
        assertEquals(SessionStatus.CANCELLED, app.cancelSession(session.id).status)
        app.updateWorkout(workout.id, "Renamed after cancel")
        val next = app.startSession(workout.id)
        assertFalse(next.exercises.single().keepNextTargetUnchanged)
        app.recordExerciseOutcome(next.id, exercise.id, ExerciseOutcome.COMPLETED)
        app.finishSession(next.id)
        assertEquals(105.0, repository.exercises.getValue(exercise.id).currentWeightLb)
    }

    @Test
    fun `substitution must target this workout and cannot duplicate a performed exercise`() {
        val first = app.createExercise("First", 3, 5, 50.0, 0.0, 0.0)
        val second = app.createExercise("Second", 3, 5, 60.0, 0.0, 0.0)
        val substitute = app.createExercise("Substitute", 3, 5, 70.0, 0.0, 0.0)
        val workout = app.createWorkout("Two exercises")
        app.addExerciseToWorkout(workout.id, first.id)
        app.addExerciseToWorkout(workout.id, second.id)

        assertFailsWith<WorkoutException> {
            app.startSession(workout.id, substitutions = mapOf("not-in-workout" to substitute.id))
        }
        assertFailsWith<WorkoutException> {
            app.startSession(workout.id, substitutions = mapOf(first.id to substitute.id, second.id to substitute.id))
        }
    }

    @Test
    fun `time target is snapshotted and completed progression still changes weight`() {
        val exercise = app.createExercise(
            name = "Plank",
            setCount = 3,
            repCount = 1,
            currentWeightLb = 0.0,
            increaseLb = 0.0,
            decreaseLb = 0.0,
            targetType = ExerciseTargetType.TIME,
            durationSeconds = 45,
        )
        val workout = app.createWorkout("Core")
        app.addExerciseToWorkout(workout.id, exercise.id)

        val session = app.startSession(workout.id)
        val entry = session.exercises.single()
        assertEquals(ExerciseTargetType.TIME, entry.performedTargetType)
        assertEquals(45, entry.performedDurationSeconds)
        app.updateExercise(exercise.id, "Plank", 4, 1, 0.0, 0.0, 0.0, ExerciseTargetType.TIME, 60)
        assertEquals(45, app.getSession(session.id)!!.exercises.single().performedDurationSeconds)

        app.recordExerciseOutcome(session.id, exercise.id, ExerciseOutcome.COMPLETED)
        app.finishSession(session.id)
        assertEquals(0.0, repository.exercises.getValue(exercise.id).currentWeightLb)
    }

    @Test
    fun `session-only additions work before and during a workout and can be removed`() {
        val planned = app.createExercise("Planned", 3, 5, 50.0, 5.0, 5.0)
        val preStart = app.createExercise("Pre-start add", 2, 10, 20.0, 2.0, 2.0)
        val during = app.createExercise("During add", 4, 8, 30.0, 3.0, 3.0)
        val workout = app.createWorkout("Flexible")
        app.addExerciseToWorkout(workout.id, planned.id)

        val session = app.startSession(workout.id, additionalExerciseIds = listOf(preStart.id))
        assertEquals(2, session.exercises.size)
        assertTrue(session.exercises.last().isAdHoc)
        assertEquals(1, session.exercises.last().position)
        assertFailsWith<WorkoutException> { app.startSession(workout.id, additionalExerciseIds = listOf(planned.id)) }

        val withDuring = app.addExerciseToSession(session.id, during.id)
        assertEquals(3, withDuring.exercises.size)
        assertTrue(withDuring.exercises.last().isAdHoc)
        assertFailsWith<WorkoutException> { app.addExerciseToSession(session.id, during.id) }
        app.updateExercise(during.id, "During add edited", 1, 1, 99.0, 9.0, 9.0, ExerciseTargetType.TIME, 90)
        val duringSnapshot = app.getSession(session.id)!!.exercises.last()
        assertEquals("During add", duringSnapshot.performedExerciseName)
        assertEquals(30.0, duringSnapshot.performedWeightLb)
        assertEquals(ExerciseTargetType.REPS, duringSnapshot.performedTargetType)
        assertEquals(8, duringSnapshot.performedRepCount)
        val afterRemove = app.removeExerciseFromSession(session.id, withDuring.exercises.last().id)
        assertEquals(2, afterRemove.exercises.size)
        assertFailsWith<WorkoutException> { app.removeExerciseFromSession(session.id, afterRemove.exercises.first().id) }

        afterRemove.exercises.forEach { app.recordExerciseOutcome(session.id, it.plannedExerciseId, ExerciseOutcome.COMPLETED) }
        val completed = app.finishSession(session.id)
        assertEquals(2, completed.exercises.size)
        assertEquals(55.0, repository.exercises.getValue(planned.id).currentWeightLb)
        assertEquals(22.0, repository.exercises.getValue(preStart.id).currentWeightLb)
        assertEquals(99.0, repository.exercises.getValue(during.id).currentWeightLb)
        assertTrue(app.history().single().exercises.all { it.isAdHoc || it.performedExerciseId == planned.id })
    }

    @Test
    fun `invalid time duration and duplicate active additions are rejected`() {
        assertFailsWith<WorkoutException> {
            app.createExercise("Invalid time", 1, 1, 0.0, 0.0, 0.0, ExerciseTargetType.TIME, 0)
        }
        val planned = app.createExercise("Planned", 1, 1, 0.0, 0.0, 0.0)
        val added = app.createExercise("Added", 1, 1, 0.0, 0.0, 0.0)
        val workout = app.createWorkout("Duplicate")
        app.addExerciseToWorkout(workout.id, planned.id)
        val session = app.startSession(workout.id)
        app.addExerciseToSession(session.id, added.id)
        assertFailsWith<WorkoutException> { app.addExerciseToSession(session.id, added.id) }
    }

    @Test
    fun `referenced exercise cannot be archived until its active workout is archived`() {
        val exercise = app.createExercise("Referenced", 3, 5, 50.0, 0.0, 0.0)
        val workout = app.createWorkout("Reference")
        app.addExerciseToWorkout(workout.id, exercise.id)

        assertFailsWith<WorkoutException> { app.archiveExercise(exercise.id) }
        app.archiveWorkout(workout.id)
        assertTrue(app.archiveExercise(exercise.id).archived)
    }
    @Test
    fun `movement advancement requires confirmation and a complete unchanged target`() {
        val (owner, workout, easy, hard) = movementFixture()
        fun rung() = repository.exercises.getValue(owner.id).movementLadder!!.currentRung
        for ((outcome, upper) in listOf(
            ExerciseOutcome.NOT_COMPLETED to null,
            ExerciseOutcome.TOO_HARD to null,
            ExerciseOutcome.COMPLETED to false,
        )) {
            val session = app.startSession(workout.id)
            val entry = session.exercises.single()
            val marked = app.recordExerciseOutcome(session.id, owner.id, outcome, upperRepTargetReached = upper)
            assertFalse(marked.exercises.single().canAdvanceMovement())
            assertEquals("movement_not_ready", assertFailsWith<WorkoutException> {
                app.finishSession(session.id, advanceMovementEntryIds = setOf(entry.id))
            }.code)
            assertEquals(SessionStatus.ACTIVE, app.getSession(session.id)?.status)
            app.finishSession(session.id)
            assertEquals(0, rung())
        }

        val edited = app.startSession(workout.id)
        val original = edited.exercises.single()
        app.updateSessionExercise(edited.id, original.id, original.performedExercise().copy(setCount = 1))
        val markedEdit = app.recordExerciseOutcome(edited.id, owner.id, ExerciseOutcome.COMPLETED, upperRepTargetReached = true)
        assertFalse(markedEdit.exercises.single().canAdvanceMovement())
        app.finishSession(edited.id)
        assertEquals(0, rung())

        val unconfirmed = app.startSession(workout.id)
        app.recordExerciseOutcome(unconfirmed.id, owner.id, ExerciseOutcome.COMPLETED, upperRepTargetReached = true)
        app.finishSession(unconfirmed.id)
        assertEquals(0, rung())

        val held = app.startSession(workout.id)
        val heldEntry = held.exercises.single()
        app.recordExerciseOutcome(held.id, owner.id, ExerciseOutcome.COMPLETED, upperRepTargetReached = true)
        val markedHeld = app.setKeepNextTargetUnchanged(held.id, heldEntry.id, true)
        val finishedHeld = app.finishSession(held.id, advanceMovementEntryIds = setOf(heldEntry.id))
        assertEquals(markedHeld.exercises, finishedHeld.exercises)
        assertEquals(0, rung())

        val session = app.startSession(workout.id)
        val marked = app.recordExerciseOutcome(session.id, owner.id, ExerciseOutcome.COMPLETED, upperRepTargetReached = true)
        val entry = marked.exercises.single()
        assertFalse(entry.keepNextTargetUnchanged)
        assertTrue(entry.canAdvanceMovement())
        val finished = app.finishSession(session.id, advanceMovementEntryIds = setOf(entry.id))
        assertEquals(finished, app.finishSession(session.id, advanceMovementEntryIds = setOf(entry.id)))
        assertEquals(1, rung())
        assertEquals(5.0, repository.exercises.getValue(easy.id).currentWeightLb)
        assertEquals(10.0, repository.exercises.getValue(owner.id).currentWeightLb)

        val final = app.startSession(workout.id)
        val finalEntry = final.exercises.single()
        assertEquals(hard.id, finalEntry.performedExerciseId)
        assertEquals(35, finalEntry.performedDurationSeconds)
        assertTrue(finalEntry.performedMovementLevel!!.isFinal)
        val finalMarked = app.recordExerciseOutcome(final.id, owner.id, ExerciseOutcome.COMPLETED)
        assertFalse(finalMarked.exercises.single().canAdvanceMovement())
        app.finishSession(final.id)
        assertEquals(1, rung())

        app.updateExercise(easy.id, "Renamed movement", 10, 10, 5.0, 2.0, 2.0)
        val history = app.history().single { it.id == session.id }.exercises.single()
        assertEquals("Incline push-up", history.performedExerciseName)
        assertEquals(2, history.performedSetCount)
        assertEquals(10, history.performedMaxRepCount)
        assertEquals(TargetSide.PER_SIDE, history.performedTargetSide)
        assertEquals(0, history.performedMovementLevel?.rung)
    }

    @Test
    fun `easier session rung preserves plan until permanent regression is selected`() {
        val (owner, workout, easy, hard) = movementFixture()
        val first = app.startSession(workout.id)
        app.recordExerciseOutcome(first.id, owner.id, ExerciseOutcome.COMPLETED, upperRepTargetReached = true)
        app.finishSession(first.id, advanceMovementEntryIds = setOf(first.exercises.single().id))

        val second = app.startSession(workout.id)
        val entryId = second.exercises.single().id
        app.setKeepNextTargetUnchanged(second.id, entryId, true)
        val easier = app.selectEasierSessionMovement(second.id, entryId, 0).exercises.single()
        assertTrue(easier.keepNextTargetUnchanged)
        val restoredProgression = app.setKeepNextTargetUnchanged(second.id, entryId, false).exercises.single()
        assertEquals(easier.copy(keepNextTargetUnchanged = false), restoredProgression)
        assertEquals(easy.id, easier.performedExerciseId)
        assertEquals(8, easier.performedRepCount)
        assertEquals(35, easier.plannedDurationSeconds)
        assertFalse(easier.performedMovementLevel!!.isCurrentRung)
        val marked = app.recordExerciseOutcome(second.id, owner.id, ExerciseOutcome.COMPLETED, upperRepTargetReached = true)
        assertFalse(marked.exercises.single().canAdvanceMovement())
        assertFailsWith<WorkoutException> { app.selectEasierMovement(owner.id, 0) }
        app.finishSession(second.id)
        assertEquals(hard.id, repository.exercises.getValue(owner.id).movementLadder?.current?.exerciseId)
        assertEquals(easy.id, app.selectEasierMovement(owner.id, 0).movementLadder?.current?.exerciseId)
        assertEquals(null, app.setMovementLadder(owner.id, emptyList()).movementLadder)
        assertEquals(easier.performedMovementLevel, app.getSession(second.id)?.exercises?.single()?.performedMovementLevel)
    }

    @Test
    fun `ladder import reconciles links and refuses skipped collapsed and changed mappings`() {
        val (owner, _, easy, hard) = movementFixture()
        val exported = app.programs.exportProgram()
        assertEquals(exported, ProgramJson.decode(ProgramJson.encode(exported)))
        val ownerPlan = exported.exercises.single { it.name == owner.name }
        val easyKey = easy.name
        val hardKey = hard.name
        val withoutWorkouts = exported.copy(workouts = emptyList())
        assertTrue(app.programs.preview(withoutWorkouts).problems.isEmpty())
        val skip = mapOf(easyKey to ProgramExerciseAction.Skip)
        assertEquals("program_reference", app.programs.preview(withoutWorkouts, skip).problems.single().code)
        val collapse = mapOf(hardKey to ProgramExerciseAction.Reuse(easy.id))
        assertEquals("invalid_ladder", app.programs.preview(withoutWorkouts, collapse).problems.single().code)
        val changed = ownerPlan.copy(movementLadder = ownerPlan.movementLadder!!.copy(currentRung = 1))
        val mismatched = withoutWorkouts.copy(exercises = withoutWorkouts.exercises.map { if (it.key == changed.key) changed else it })
        assertEquals("program_mapping", app.programs.preview(mismatched).problems.single().code)
        assertEquals(0, repository.exercises.getValue(owner.id).movementLadder?.currentRung)
        assertFailsWith<WorkoutException> { app.archiveExercise(easy.id) }
        assertFailsWith<WorkoutException> { app.setMovementLadder(easy.id, listOf(MovementRung(owner.id, 2, ProgramTarget.Reps(5)), MovementRung(hard.id, 2, ProgramTarget.Reps(5)))) }

        val freshRepo = InMemoryWorkoutRepository()
        val fresh = WorkoutApplication(freshRepo, TestClock(), UuidIdGenerator())
        fresh.programs.importProgram(exported)
        assertEquals(exported, fresh.programs.exportProgram())
        val imported = fresh.startSession(fresh.listWorkouts().single().id).exercises.single()
        assertEquals(easy.name, imported.performedExerciseName)
        assertTrue(imported.performedExerciseId != easy.id)
    }

    private data class MovementFixture(val owner: Exercise, val workout: Workout, val easy: Exercise, val hard: Exercise)

    private fun movementFixture(): MovementFixture {
        val owner = app.createExercise("Push-up progression", 3, 8, 10.0, 5.0, 5.0)
        val easy = app.createExercise("Incline push-up", 3, 8, 5.0, 2.0, 2.0)
        val hard = app.createExercise("Push-up hold", 3, 8, 0.0, 0.0, 0.0)
        app.setMovementLadder(owner.id, listOf(
            MovementRung(easy.id, 2, ProgramTarget.RepRange(8, 10, TargetSide.PER_SIDE)),
            MovementRung(hard.id, 3, ProgramTarget.Time(35)),
        ))
        val workout = app.createWorkout("Generic workout")
        app.addExerciseToWorkout(workout.id, owner.id)
        return MovementFixture(owner, workout, easy, hard)
    }

}
