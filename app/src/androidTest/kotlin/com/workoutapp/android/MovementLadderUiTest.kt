package com.workoutapp.android

import android.app.UiAutomation
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.workoutapp.core.ExerciseOutcome
import com.workoutapp.core.MovementRung
import com.workoutapp.core.Progression
import com.workoutapp.core.TargetSide
import com.workoutapp.core.ProgramTarget
import com.workoutapp.core.WorkoutApplication
import com.workoutapp.storage.SqlWorkoutRepository
import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MovementLadderUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation: UiAutomation get() = instrumentation.uiAutomation

    @Test
    fun completesAdvancesRegressesAndShowsFrozenHistory() {
        check(isEmulatorProperty("ro.boot.qemu") || isEmulatorProperty("ro.kernel.qemu")) {
            "Run the test on an isolated Android emulator."
        }
        val ownerId = AndroidSqlExecutor(instrumentation.targetContext).use { sql ->
            val app = WorkoutApplication(SqlWorkoutRepository(sql))
            check(app.listExercises(includeArchived = true).isEmpty() && app.listWorkouts(includeArchived = true).isEmpty()) {
                "Use a fresh emulator installation."
            }
            val easy = app.createExercise("Assisted movement", 1, 1, 0.0, 0.0, 0.0)
            val hard = app.createExercise("Static hold", 1, 1, 0.0, 0.0, 0.0)
            val owner = app.createExercise("Movement practice", 1, 1, 0.0, 0.0, 0.0)
            app.setMovementLadder(owner.id, listOf(
                MovementRung(easy.id, 2, ProgramTarget.RepRange(6, 8)),
                MovementRung(hard.id, 3, ProgramTarget.Time(25)),
            ))
            val workout = app.createWorkout("Generic ladder workout")
            app.addExerciseToWorkout(workout.id, owner.id)
            app.assignWorkoutToDays(workout.id, setOf(LocalDate.now().dayOfWeek))
            owner.id
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            startWorkout()
            tap("Upper target reached")
            reveal("Advance to the next rung when I finish")
            tap("Advance to the next rung when I finish")
            tap("Keep next target unchanged")
            assertKeepNextTargetUnchanged(expected = true)
            awaitHidden("Advance to the next rung when I finish")
            tap("Keep next target unchanged")
            assertKeepNextTargetUnchanged(expected = false)
            reveal("Advance to the next rung when I finish")
            tap("Keep next target unchanged")
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            tap("Resume workout")
            awaitText("Active workout")
            awaitText("1 of 1 exercises marked")
            reveal("Keep next target unchanged")
            assertKeepNextTargetUnchanged(expected = true)
            awaitHidden("Advance to the next rung when I finish")
            finishWorkout()

            startWorkout()
            awaitText("To advance, complete 2 sets of 8 reps.")
            reveal("Keep next target unchanged")
            assertKeepNextTargetUnchanged(expected = false)
            tap("Within range")
            assertFalse(isVisible("Advance to the next rung when I finish"))
            finishWorkout()

            startWorkout()
            tap("Too hard")
            assertFalse(isVisible("Advance to the next rung when I finish"))
            finishWorkout()

            startWorkout()
            tap("Upper target reached")
            tap("Advance to the next rung when I finish")
            finishWorkout()

            startWorkout()
            awaitText("Final rung")
            awaitText("3 sets × 25 sec  ·  Rung 2 of 2")
            tap("Choose an easier rung")
            tap("1. Assisted movement · 2 sets × 6–8 reps")
            awaitText("Easier rung for this workout")
            tap("Upper target reached")
            assertFalse(isVisible("Advance to the next rung when I finish"))
            finishWorkout()

            startWorkout()
            awaitText("Final rung")
            tap("Completed")
            assertFalse(isVisible("Advance to the next rung when I finish"))
            finishWorkout()
        }

        val holdDate = "2023-03-21"
        val assistedDate = "2023-03-20"
        AndroidSqlExecutor(instrumentation.targetContext).use { sql ->
            val repository = SqlWorkoutRepository(sql)
            val history = WorkoutApplication(repository).history()
            val hold = history.single { it.exercises.single().performedMovementLevel?.rung == 1 }
            val assisted = history.first { it.exercises.single().upperRepTargetReached == true }
            repository.updateSession(hold.copy(localDate = holdDate))
            repository.updateSession(assisted.copy(localDate = assistedDate))
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            tap("History")
            tap("$holdDate  ·  1 exercise")
            awaitText("Static hold")
            awaitText("3 sets × 25 sec  ·  Rung 2 of 2")
            awaitText("Completed")
            assertFalse(isVisible("Workout note"))
            assertFalse(isVisible("Exercise note"))
            screenshot("05-blank-notes", "history-screens")
            tap("Back")
            tap("$assistedDate  ·  1 exercise")
            awaitText("Assisted movement")
            awaitText("2 sets × 6–8 reps  ·  Rung 1 of 2")
            awaitText("Completed at upper target")
            pressBack()
            awaitText("History")

            tap("Plans")
            tap("Export program")
            tap("Save")
            awaitText("Program exported.")
            tap("Import program")
            tap("workout-program.json")
            awaitText("Review program")
            reveal("1. Assisted movement · 2 sets × 6–8 reps")
            reveal("2. Static hold · 3 sets × 25 sec · Current rung")
            tap("Cancel")
            awaitText("Plans")
        }
        AndroidSqlExecutor(instrumentation.targetContext).use { sql ->
            val app = WorkoutApplication(SqlWorkoutRepository(sql))
            assertEquals(1, app.listExercises().single { it.id == ownerId }.movementLadder?.currentRung)
            assertEquals(6, app.history().size)
            val held = app.history().single { it.exercises.single().keepNextTargetUnchanged }.exercises.single()
            assertEquals(0, held.performedMovementLevel?.rung)
            assertEquals(true, held.upperRepTargetReached)
        }
        verifyWeightedWorkout()
        verifyConfiguredHold()
        verifySavedHistoryNotes()
    }

    private fun verifyWeightedWorkout() {
        AndroidSqlExecutor(instrumentation.targetContext).use { sql ->
            val app = WorkoutApplication(SqlWorkoutRepository(sql))
            val ladderWorkout = app.listWorkouts().single()
            app.assignWorkoutToDays(ladderWorkout.id, emptySet())
            val press = app.createExercise("Weighted press", 2, 8, 30.0, 5.0, 2.5)
            val workout = app.createWorkout("Generic weighted workout")
            app.addExerciseToWorkout(workout.id, press.id)
            app.assignWorkoutToDays(workout.id, setOf(LocalDate.now().dayOfWeek))
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            startWorkout("Generic weighted workout")
            tap("Completed")
            tap("Keep next target unchanged")
            reveal("Cancel workout")
            tap("Cancel workout")
            awaitText("Cancel workout?")
            tap("Cancel workout")
            awaitText("Today")

            startWorkout("Generic weighted workout")
            awaitText("2 sets × 8 reps  ·  30 lb")
            assertKeepNextTargetUnchanged(expected = false)
            tap("Too hard")
            tap("Keep next target unchanged")
            finishWorkout()

            startWorkout("Generic weighted workout")
            awaitText("2 sets × 8 reps  ·  30 lb")
            assertKeepNextTargetUnchanged(expected = false)
            tap("Completed")
            finishWorkout()

            startWorkout("Generic weighted workout")
            awaitText("2 sets × 8 reps  ·  35 lb")
        }
        AndroidSqlExecutor(instrumentation.targetContext).use { sql ->
            val app = WorkoutApplication(SqlWorkoutRepository(sql))
            app.cancelSession(checkNotNull(app.activeSession()).id)
            assertEquals(2, app.history().count { it.workoutName == "Generic weighted workout" })
        }
    }

    private fun verifyConfiguredHold() {
        ActivityScenario.launch(MainActivity::class.java).use {
            tap("Plans")
            tap("New exercise")
            setField("Name", "Side plank practice")
            tap("Time")
            tap("Per side")
            reveal("Progression dimension · Weight")
            tap("Progression dimension · Weight")
            tap("Hold duration")
            reveal("Hold step (sec)")
            setField("Hold step (sec)", "10")
            setField("Hold cap (sec)", "65")
            screenshot("01-hold-progression-editor")
            reveal("Save exercise")
            tap("Save exercise")
            awaitText("Build reusable workouts")
        }
        val exerciseId = AndroidSqlExecutor(instrumentation.targetContext).use { sql ->
            val app = WorkoutApplication(SqlWorkoutRepository(sql))
            app.listWorkouts().forEach { app.assignWorkoutToDays(it.id, emptySet()) }
            val exercise = app.listExercises().single { it.name == "Side plank practice" }
            assertEquals(60, exercise.durationSeconds)
            assertEquals(Progression.HoldDuration(10, 65), exercise.progression)
            val workout = app.createWorkout("Generic hold workout")
            app.addExerciseToWorkout(workout.id, exercise.id)
            app.assignWorkoutToDays(workout.id, setOf(LocalDate.now().dayOfWeek))
            exercise.id
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            startWorkout("Generic hold workout")
            awaitText("3 sets × 60 sec per side  ·  0 lb")
            awaitText("Hold duration +10 sec, cap 65 sec")
            tap("Completed")
            finishWorkout()

            startWorkout("Generic hold workout")
            awaitText("3 sets × 65 sec per side  ·  0 lb")
            screenshot("02-hold-at-cap")
            reveal("Cancel workout")
            tap("Cancel workout")
            awaitText("Cancel workout?")
            tap("Cancel workout")
            awaitText("Today")
        }
        AndroidSqlExecutor(instrumentation.targetContext).use { sql ->
            val app = WorkoutApplication(SqlWorkoutRepository(sql))
            val exercise = app.listExercises().single { it.id == exerciseId }
            assertEquals(65, exercise.durationSeconds)
            assertEquals(Progression.HoldDuration(10, 65), exercise.progression)
            val entry = app.history().single { it.workoutName == "Generic hold workout" }.exercises.single()
            assertEquals(60, entry.performedDurationSeconds)
            assertEquals(TargetSide.PER_SIDE, entry.performedTargetSide)
        }
    }

    private fun verifySavedHistoryNotes() {
        val workoutName = "Step-up practice"
        val workoutNote = "Steady pace. Keep the same setup next time."
        val exerciseNote = "Pause briefly at the top of each rep."
        val earlierWorkoutName = "Earlier practice"
        val earlierExerciseNote = "The substitute was more comfortable."
        val earlierWorkoutNote = listOf(
            "Use this entry to compare setups across sessions.",
            "Start with a lighter warm-up.",
            "Keep the bench clear between sets.",
            "The first set helped establish the tempo.",
            "Rest a little longer before the second set.",
            "Keep the same grip for the whole set.",
            "Check that the last rep matches the first.",
            "Take time to reset between the movements.",
            "Save the adjusted target for this workout.",
            "Finish with a short cooldown.",
            "Record how the alternate setup felt.",
            "Record any changes in the exercise note.",
            "Compare with the next session before changing the plan.",
            "End of the saved workout note.",
        ).joinToString("\n\n")

        AndroidSqlExecutor(instrumentation.targetContext).use { sql ->
            val app = WorkoutApplication(SqlWorkoutRepository(sql))
            app.listWorkouts().forEach { app.assignWorkoutToDays(it.id, emptySet()) }
            val plannedRow = app.createExercise("Planned row", 3, 8, 30.0, 0.0, 0.0)
            val substitute = app.createExercise("Supported row", 2, 6, 15.0, 0.0, 0.0, maxRepCount = 10)
            val cooldown = app.createExercise("Cooldown practice", 1, 5, 0.0, 0.0, 0.0)
            val earlierWorkout = app.createWorkout(earlierWorkoutName)
            app.addExerciseToWorkout(earlierWorkout.id, plannedRow.id)
            app.addExerciseToWorkout(earlierWorkout.id, cooldown.id)
            val earlier = app.startSession(
                earlierWorkout.id, localDate = "2023-03-14", substitutions = mapOf(plannedRow.id to substitute.id),
            )
            app.recordExerciseOutcome(earlier.id, plannedRow.id, ExerciseOutcome.COMPLETED, earlierExerciseNote, false)
            app.recordExerciseOutcome(earlier.id, cooldown.id, ExerciseOutcome.NOT_COMPLETED, " \n ")
            app.finishSession(earlier.id, earlierWorkoutNote)

            val stepUp = app.createExercise("Weighted step-up", 3, 8, 10.0, 2.5, 0.0)
            val workout = app.createWorkout(workoutName)
            app.addExerciseToWorkout(workout.id, stepUp.id)
            app.assignWorkoutToDays(workout.id, setOf(LocalDate.now().dayOfWeek))
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            startWorkout(workoutName)
            reveal("Exercise notes")
            setField("Exercise notes", exerciseNote)
            tap("Completed")
            reveal("Workout notes")
            setField("Workout notes", workoutNote)
            finishWorkout()
        }
        val beforeViewing = AndroidSqlExecutor(instrumentation.targetContext).use { sql ->
            val app = WorkoutApplication(SqlWorkoutRepository(sql))
            val saved = app.history().single { it.workoutName == workoutName }
            assertEquals(workoutNote, saved.note)
            assertEquals(exerciseNote, saved.exercises.single().note)
            Triple(app.history(), app.listWorkouts(), app.listExercises())
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            tap("History")
            awaitText(workoutName)
            assertFalse(isVisible(workoutNote))
            assertFalse(isVisible(exerciseNote))
            assertFalse(isVisible("Weighted step-up"))
            screenshot("01-history-list", "history-screens")

            tap(workoutName)
            awaitText(workoutNote)
            awaitText("Weighted step-up")
            awaitText("3 sets × 8 reps  ·  10 lb")
            awaitText("Completed")
            awaitText(exerciseNote)
            screenshot("02-saved-notes", "history-screens")
            tap("Back")
            awaitText("History")

            reveal(earlierWorkoutName)
            tap(earlierWorkoutName)
            awaitText("2023-03-14")
            awaitText(earlierWorkoutNote)
            assertFalse(isVisible(earlierExerciseNote))
            screenshot("03-earlier-workout-note", "history-screens")
            reveal(earlierExerciseNote)
            awaitText("Supported row")
            awaitText("2 sets × 6–10 reps  ·  15 lb")
            awaitText("Completed within range")
            reveal("Not completed")
            awaitText("Cooldown practice")
            assertFalse(isVisible("Planned row"))
            assertEquals(1, visibleNodes().count { it.text?.toString() == "Exercise note" })
            screenshot("04-earlier-scrolled", "history-screens")
            pressBack()
            awaitText(earlierWorkoutName)
            assertFalse(isVisible("Workout details"))
        }
        AndroidSqlExecutor(instrumentation.targetContext).use { sql ->
            val app = WorkoutApplication(SqlWorkoutRepository(sql))
            assertEquals(beforeViewing, Triple(app.history(), app.listWorkouts(), app.listExercises()))
        }
    }

    private fun setField(label: String, value: String) {
        val action = AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT.id
        val node = awaitText(label)
        val labelBounds = Rect().also(node::getBoundsInScreen)
        val field = generateSequence(node) { it.parent }.firstOrNull { candidate ->
            candidate.actionList.any { it.id == action }
        } ?: visibleNodes().firstOrNull { candidate ->
            candidate.actionList.any { it.id == action } &&
                Rect().also(candidate::getBoundsInScreen).contains(labelBounds.centerX(), labelBounds.centerY())
        } ?: error("Cannot edit $label")
        val arguments = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        assertTrue("Could not edit $label", field.performAction(action, arguments))
        instrumentation.waitForIdleSync()
    }

    private fun screenshot(name: String, directoryName: String = "progression-screens") {
        SystemClock.sleep(500)
        instrumentation.waitForIdleSync()
        val directory = File(instrumentation.targetContext.filesDir, directoryName).apply { mkdirs() }
        val bitmap = checkNotNull(automation.takeScreenshot())
        try {
            File(directory, "$name.png").outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun assertKeepNextTargetUnchanged(expected: Boolean) {
        awaitText("Keep next target unchanged")
        AndroidSqlExecutor(instrumentation.targetContext).use { sql ->
            val app = WorkoutApplication(SqlWorkoutRepository(sql))
            val entry = checkNotNull(app.activeSession()).exercises.single()
            assertEquals("Saved checkbox selection for ${entry.performedExerciseName}", expected, entry.keepNextTargetUnchanged)
        }
    }

    private fun awaitHidden(text: String) {
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (isVisible(text) && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(100)
        }
        assertFalse("Still visible: $text", isVisible(text))
    }

    private fun isEmulatorProperty(property: String): Boolean =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("getprop $property"))
            .bufferedReader().use { it.readText().trim() == "1" }

    private fun startWorkout(workoutName: String = "Generic ladder workout") {
        if (isVisible("Resume workout")) error("A test workout is still active")
        tap("Start workout")
        awaitText("Customize $workoutName")
        tap("Start workout")
        awaitText("Active workout")
    }

    private fun finishWorkout() {
        reveal("Finish workout")
        tap("Finish workout")
        awaitText("Today")
    }

    private fun tap(text: String) {
        val node = awaitText(text)
        val clickAction = AccessibilityNodeInfo.ACTION_CLICK
        val clickable = generateSequence(node) { it.parent }.firstOrNull { candidate ->
            candidate.isEnabled && candidate.actionList.any { it.id == clickAction }
        }
        if (clickable != null) {
            assertTrue("Could not activate $text", clickable.performAction(clickAction))
        } else {
            val bounds = Rect().also(node::getBoundsInScreen)
            val now = SystemClock.uptimeMillis()
            sendTouch(now, MotionEvent.ACTION_DOWN, bounds.exactCenterX(), bounds.exactCenterY())
            sendTouch(now, MotionEvent.ACTION_UP, bounds.exactCenterX(), bounds.exactCenterY())
        }
        instrumentation.waitForIdleSync()
    }

    private fun pressBack() {
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("input keyevent KEYCODE_BACK"))
            .bufferedReader().use { it.readText() }
        instrumentation.waitForIdleSync()
    }

    private fun reveal(text: String) {
        repeat(3) {
            if (isVisible(text)) return
            swipeUp()
        }
        awaitText(text)
    }

    private fun swipeUp() {
        val bounds = Rect()
        checkNotNull(automation.rootInActiveWindow).getBoundsInScreen(bounds)
        val x = bounds.exactCenterX()
        val start = bounds.top + bounds.height() * 0.82f
        val end = bounds.top + bounds.height() * 0.32f
        val now = SystemClock.uptimeMillis()
        sendTouch(now, MotionEvent.ACTION_DOWN, x, start)
        repeat(8) { step ->
            SystemClock.sleep(35)
            sendTouch(now, MotionEvent.ACTION_MOVE, x, start + (end - start) * (step + 1) / 8)
        }
        sendTouch(now, MotionEvent.ACTION_UP, x, end)
        instrumentation.waitForIdleSync()
    }

    private fun sendTouch(down: Long, action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        try {
            assertTrue(automation.injectInputEvent(event, true))
        } finally {
            event.recycle()
        }
    }

    private fun isVisible(text: String): Boolean = findText(text) != null

    private fun awaitText(text: String): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 12_000
        do {
            findText(text)?.let { return it }
            SystemClock.sleep(100)
        } while (SystemClock.uptimeMillis() < deadline)
        val visibleLabels = visibleNodes()
            .flatMap { sequenceOf(it.text, it.contentDescription) }
            .filterNotNull().distinct().take(30).joinToString()
        error("Could not find visible text: $text. Visible labels: $visibleLabels")
    }

    private fun findText(text: String): AccessibilityNodeInfo? = visibleNodes().firstOrNull { node ->
        node.text?.toString().equals(text, ignoreCase = true) ||
            node.contentDescription?.toString().equals(text, ignoreCase = true)
    }

    private fun visibleNodes(): Sequence<AccessibilityNodeInfo> = sequence {
        val root = automation.rootInActiveWindow ?: return@sequence
        val pending = ArrayDeque<AccessibilityNodeInfo>()
        pending.addLast(root)
        while (pending.isNotEmpty()) {
            val node = pending.removeLast()
            if (node.isVisibleToUser) yield(node)
            for (index in node.childCount - 1 downTo 0) {
                node.getChild(index)?.let(pending::addLast)
            }
        }
    }
}
