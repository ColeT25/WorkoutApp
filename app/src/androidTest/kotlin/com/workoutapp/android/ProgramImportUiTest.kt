package com.workoutapp.android

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.workoutapp.core.ExerciseOutcome
import com.workoutapp.core.ProgramExercise
import com.workoutapp.core.ProgramJson
import com.workoutapp.core.ProgramTarget
import com.workoutapp.core.ProgramWorkout
import com.workoutapp.core.WorkoutApplication
import com.workoutapp.core.WorkoutProgram
import com.workoutapp.storage.SqlWorkoutRepository
import java.io.File
import java.time.DayOfWeek
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProgramImportUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation get() = instrumentation.uiAutomation
    private val context get() = instrumentation.targetContext

    @Test
    fun reviewsCancelsAndImportsSyntheticPrograms() {
        check(shell("getprop ro.boot.qemu") == "1" || shell("getprop ro.kernel.qemu") == "1")
        val benchId = withApp { app ->
            check(app.listExercises(includeArchived = true).isEmpty() && app.listWorkouts(includeArchived = true).isEmpty())
            val bench = app.createExercise("Bench Press", 3, 8, 125.0, 5.0, 5.0)
            val squat = app.createExercise("Goblet Squat", 2, 10, 45.0, 5.0, 5.0)
            val monday = app.createWorkout("Monday Strength")
            val friday = app.createWorkout("Friday Strength")
            app.addExerciseToWorkout(monday.id, bench.id)
            app.addExerciseToWorkout(monday.id, squat.id)
            app.addExerciseToWorkout(friday.id, bench.id)
            app.assignWorkoutToDays(monday.id, setOf(DayOfWeek.MONDAY))
            app.assignWorkoutToDays(friday.id, setOf(DayOfWeek.FRIDAY))
            val session = app.startSession(friday.id, "2025-01-03")
            app.recordExerciseOutcome(session.id, bench.id, ExerciseOutcome.COMPLETED, "Synthetic session")
            app.setKeepNextTargetUnchanged(session.id, session.exercises.single().id, true)
            app.finishSession(session.id)
            bench.id
        }
        val before = withApp { app ->
            Triple(app.listExercises(includeArchived = true), app.listWorkouts(includeArchived = true), app.history())
        }
        val mixedFile = "synthetic-mixed-conflicts.json"
        val firstFile = "synthetic-conflict.json"
        val secondFile = "synthetic-separate-copy.json"
        val resolver = context.contentResolver
        val files = mutableListOf<Uri>()
        try {
            files += writeFixture(mixedFile, "Travel Strength", "Saturday Strength", includeWorkoutConflicts = true)
            files += writeFixture(firstFile, "Travel Strength", "Saturday Strength")
            files += writeFixture(secondFile, "Travel Strength B", "Saturday Strength B")
            ActivityScenario.launch(MainActivity::class.java).use {
                tap("Plans")
                openFixture(firstFile)
                tap("Review Bench Press")
                tap("Keep both")
                openConfirmation()
                await("Create 2 exercises")
                await("Incoming · Travel Strength")
                screenshot("03-final-confirmation")
                tap("Cancel")
                await("Plans")

                openFixture(mixedFile)
                await("Needs a decision")
                await("Ready to import")
                screenshot("01-initial-preview")
                tap("Review Bench Press")
                await("On this phone")
                await("Incoming")
                await("125 lb")
                await("115 lb")
                await("Used on this phone by Friday Strength, Monday Strength.")
                await("Use my existing exercise")
                await("Keep both")
                screenshot("02-exercise-decision")
                tap("Keep both")
                skipPlank()
                reveal("Skip Mobility Only")
                await("Every exercise in \"Mobility Only\" was skipped. Restore an exercise, add one in the workout editor, or skip this workout.")
                tap("Cancel")
                await("Plans")

                openFixture(firstFile)
                tap("Review Bench Press")
                tap("Keep both")
                skipPlank()
                openConfirmation()
                await("Create 1 exercise")
                screenshot("03-final-confirmation")
                withApp { app ->
                    assertEquals(before, Triple(app.listExercises(true), app.listWorkouts(true), app.history()))
                }
                tap("Cancel")
                await("Plans")
                withApp { app ->
                    assertEquals(before, Triple(app.listExercises(true), app.listWorkouts(true), app.history()))
                }

                openFixture(firstFile)
                tap("Review Bench Press")
                tap("Use my existing exercise")
                skipPlank()
                openConfirmation()
                await("Reuse 2 exercises")
                await("Create 0 exercises")
                await("Add 2 workouts")
                await("Exercises · Forearm Plank")
                await("Incoming · Travel Strength")
                screenshot("03-final-confirmation")
                tap("Confirm import")
                await("Plans")
                withApp { app ->
                    assertEquals(before.first, app.listExercises(true))
                    assertEquals(before.second, app.listWorkouts(true).filter { it.id in before.second.map { workout -> workout.id } })
                    assertEquals(before.third, app.history())
                    assertEquals(benchId, app.listWorkouts().single { it.name == "Travel Strength" }.exercises.first().exerciseId)
                    assertEquals(benchId, app.listWorkouts().single { it.name == "Saturday Strength" }.exercises.single().exerciseId)
                    assertEquals(setOf("Monday Strength", "Travel Strength"), app.getTodayWorkouts(DayOfWeek.MONDAY).map { it.name }.toSet())
                    assertFalse(app.listWorkouts().any { it.name == "Mobility Only" })
                }

                openFixture(secondFile)
                tap("Review Bench Press")
                reveal("Edit before keeping both")
                tap("Edit before keeping both")
                val name = await("Bench Press (imported)") {
                    it.actionList.any { action -> action.id == AccessibilityNodeInfo.ACTION_SET_TEXT }
                }
                assertTrue(name.performAction(
                    AccessibilityNodeInfo.ACTION_SET_TEXT,
                    Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Travel Bench Press") },
                ))
                tap("Keep separate copy")
                skipPlank()
                openConfirmation()
                await("Reuse 1 exercise")
                await("Create 1 exercise")
                tap("Confirm import")
                await("Plans")
            }
            withApp { app ->
                val exercises = app.listExercises(includeArchived = true)
                val copy = exercises.single { it.name == "Travel Bench Press" }
                assertEquals(before.first, exercises.filter { it.id != copy.id })
                assertEquals(115.0, copy.currentWeightLb, 0.0)
                assertEquals(3, copy.setCount)
                assertEquals(8, copy.repCount)
                assertEquals(5.0, copy.increaseLb, 0.0)
                assertEquals(5.0, copy.decreaseLb, 0.0)
                val workouts = app.listWorkouts(includeArchived = true)
                assertEquals(before.second, workouts.filter { it.id in before.second.map { workout -> workout.id } })
                assertEquals(copy.id, workouts.single { it.name == "Travel Strength B" }.exercises.first().exerciseId)
                assertEquals(copy.id, workouts.single { it.name == "Saturday Strength B" }.exercises.single().exerciseId)
                assertEquals(setOf("Monday Strength", "Travel Strength", "Travel Strength B"),
                    app.getTodayWorkouts(DayOfWeek.MONDAY).map { it.name }.toSet())
                assertEquals(before.third, app.history())
            }
        } finally {
            files.forEach { resolver.delete(it, null, null) }
        }
    }

    private fun skipPlank() {
        reveal("Options for Forearm Plank")
        tap("Options for Forearm Plank")
        reveal("Skip exercise")
        tap("Skip exercise")
        reveal("Restore Forearm Plank")
    }

    private fun openConfirmation() {
        reveal("All decisions are complete.")
        repeat(3) {
            val summary = await("Review import summary")
            val bounds = Rect().also(summary::getBoundsInScreen)
            shell("input tap ${bounds.centerX()} ${bounds.centerY()}")
            val deadline = SystemClock.uptimeMillis() + 2_000
            while (SystemClock.uptimeMillis() < deadline) {
                if (find("Confirm program import") != null) return
                SystemClock.sleep(100)
            }
        }
        await("Confirm program import")
    }

    private fun openFixture(name: String) {
        tap("Import program")
        val pickerDeadline = SystemClock.uptimeMillis() + 15_000
        while (find(name) == null) {
            if (SystemClock.uptimeMillis() >= pickerDeadline) error("Could not find $name in Downloads. ${labels()}")
            val openRoots = find("Show roots") ?: find("Open navigation drawer")
            val downloads = find("Downloads")
            when {
                downloads != null -> click(downloads)
                openRoots != null -> click(openRoots)
            }
            SystemClock.sleep(300)
        }
        tap(name)
        await("Review program")
    }

    private fun writeFixture(
        fileName: String,
        monday: String,
        saturday: String,
        includeWorkoutConflicts: Boolean = false,
    ): Uri {
        val workouts = listOf(
            ProgramWorkout(monday, listOf("bench", "squat"), listOf("MONDAY")),
            ProgramWorkout(saturday, listOf("bench"), listOf("SATURDAY")),
        )
        val workoutConflicts = listOf(
            ProgramWorkout("Monday Strength", listOf("squat"), listOf("TUESDAY")),
            ProgramWorkout("Mobility Only", listOf("plank"), listOf("SUNDAY")),
        )
        val program = WorkoutProgram(
            version = 1,
            exercises = listOf(
                ProgramExercise("bench", "Bench Press", 3, ProgramTarget.Reps(8), 115.0, 5.0, 5.0),
                ProgramExercise("squat", "Goblet Squat", 2, ProgramTarget.Reps(10), 45.0, 5.0, 5.0),
                ProgramExercise("plank", "Forearm Plank", 2, ProgramTarget.Time(30), 0.0, 0.0, 0.0),
            ),
            workouts = if (includeWorkoutConflicts) workouts + workoutConflicts else workouts,
        )
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
        checkNotNull(resolver.openOutputStream(uri)).bufferedWriter().use { it.write(ProgramJson.encode(program)) }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    }

    private fun <T> withApp(block: (WorkoutApplication) -> T): T =
        AndroidSqlExecutor(context).use { block(WorkoutApplication(SqlWorkoutRepository(it))) }

    private fun screenshot(name: String) {
        // Compose can publish semantics before the emulator displays the new frame.
        SystemClock.sleep(500)
        instrumentation.waitForIdleSync()
        val directory = File(context.filesDir, "program-import-screens").apply { mkdirs() }
        val bitmap = checkNotNull(automation.takeScreenshot())
        try {
            File(directory, "$name.png").outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
    }

    private fun tap(label: String) = click(await(label))

    private fun click(node: AccessibilityNodeInfo) {
        val action = AccessibilityNodeInfo.ACTION_CLICK
        val clickable = generateSequence(node) { it.parent }.firstOrNull { candidate ->
            candidate.isEnabled && candidate.actionList.any { it.id == action }
        }
        if (clickable?.performAction(action) != true) {
            val rect = Rect().also(node::getBoundsInScreen)
            shell("input tap ${rect.centerX()} ${rect.centerY()}")
        }
        instrumentation.waitForIdleSync()
        SystemClock.sleep(150)
    }

    private fun reveal(label: String) {
        if (find(label) != null) return
        val bounds = Rect().also { checkNotNull(automation.rootInActiveWindow).getBoundsInScreen(it) }
        val x = bounds.centerX()
        val top = bounds.top + bounds.height() / 4
        val bottom = bounds.top + bounds.height() * 3 / 4
        repeat(4) {
            shell("input swipe $x $bottom $x $top 360")
            instrumentation.waitForIdleSync()
            if (find(label) != null) return
        }
        repeat(4) {
            shell("input swipe $x $top $x $bottom 360")
            instrumentation.waitForIdleSync()
            if (find(label) != null) return
        }
        await(label)
    }

    private fun await(label: String, predicate: (AccessibilityNodeInfo) -> Boolean = { true }): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 12_000
        while (SystemClock.uptimeMillis() < deadline) {
            find(label, predicate)?.let { return it }
            SystemClock.sleep(100)
        }
        error("Could not find $label. ${labels()}")
    }

    private fun find(label: String, predicate: (AccessibilityNodeInfo) -> Boolean = { true }) =
        visibleNodes().firstOrNull {
            predicate(it) && (it.text?.toString() == label || it.contentDescription?.toString() == label)
        }

    private fun labels() = visibleNodes().mapNotNull { it.text ?: it.contentDescription }.distinct().take(35).joinToString()

    private fun visibleNodes(): Sequence<AccessibilityNodeInfo> = sequence {
        val root = automation.rootInActiveWindow ?: return@sequence
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isVisibleToUser) yield(node)
            repeat(node.childCount) { node.getChild(it)?.let(queue::addLast) }
        }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).bufferedReader().use { it.readText().trim() }
}
