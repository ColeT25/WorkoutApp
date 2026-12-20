package com.workoutapp.android

import android.app.Application
import android.database.sqlite.SQLiteException
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.workoutapp.core.DEFAULT_DURATION_SECONDS
import com.workoutapp.core.Exercise
import com.workoutapp.core.ExerciseOutcome
import com.workoutapp.core.ExerciseTargetType
import com.workoutapp.core.MovementRung
import com.workoutapp.core.TargetSide
import com.workoutapp.core.Progression
import com.workoutapp.core.ProgramExerciseAction
import com.workoutapp.core.ProgramImportPreview
import com.workoutapp.core.ProgramJson
import com.workoutapp.core.Workout
import com.workoutapp.core.WorkoutApplication
import com.workoutapp.core.WorkoutProgram
import com.workoutapp.core.WorkoutException
import com.workoutapp.core.WorkoutSession
import com.workoutapp.storage.SqlWorkoutRepository
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AppScreen {
    TODAY,
    PLANS,
    PROGRAM_IMPORT,
    HISTORY,
    EXERCISE_FORM,
    WORKOUT_FORM,
    ACTIVE_SESSION,
}

data class WorkoutUiState(
    val screen: AppScreen = AppScreen.TODAY,
    val exercises: List<Exercise> = emptyList(),
    val workouts: List<Workout> = emptyList(),
    val todayWorkouts: List<Workout> = emptyList(),
    val history: List<WorkoutSession> = emptyList(),
    val activeSession: WorkoutSession? = null,
    val editingExerciseId: String? = null,
    val editingSessionExerciseId: String? = null,
    val editingWorkoutId: String? = null,
    val error: String? = null,
    val notice: String? = null,
)

data class ProgramImportDraft(
    val program: WorkoutProgram,
    val actions: Map<String, ProgramExerciseAction> = emptyMap(),
    val skippedWorkouts: Set<Int> = emptySet(),
    val separateExerciseKeys: Set<String> = emptySet(),
    val workoutsWithExercises: Set<Int> = program.workouts.indices.filter { program.workouts[it].exerciseKeys.isNotEmpty() }.toSet(),
) {
    val selectedWorkoutIndices: List<Int> get() = program.workouts.indices.filterNot { it in skippedWorkouts }

    fun selectedProgram(): WorkoutProgram = program.copy(workouts = selectedWorkoutIndices.map { program.workouts[it] })
}

data class ProgramReview(
    val draft: ProgramImportDraft,
    val preview: ProgramImportPreview,
    val phoneExercises: List<Exercise>,
    val phoneWorkouts: List<Workout>,
)

class WorkoutViewModel(application: Application) : AndroidViewModel(application) {
    private val executor = AndroidSqlExecutor(application)
    private val applicationCore = WorkoutApplication(SqlWorkoutRepository(executor))

    var state by mutableStateOf(WorkoutUiState())
        private set

    var programReview by mutableStateOf<ProgramReview?>(null)
        private set

    var programTransferRunning by mutableStateOf(false)
        private set

    init {
        refresh()
    }

    fun refresh() {
        val active = applicationCore.activeSession()
        state = state.copy(
            exercises = applicationCore.listExercises(),
            workouts = applicationCore.listWorkouts(),
            todayWorkouts = applicationCore.getTodayWorkouts(DayOfWeek.valueOf(LocalDate.now().dayOfWeek.name)),
            history = applicationCore.history(),
            activeSession = active,
        )
    }

    fun navigate(screen: AppScreen, exerciseId: String? = null, workoutId: String? = null, sessionExerciseId: String? = null) {
        state = state.copy(
            screen = screen, editingExerciseId = exerciseId, editingWorkoutId = workoutId,
            editingSessionExerciseId = sessionExerciseId, error = null, notice = null,
        )
    }

    fun previewProgram(uri: Uri) = transferDocument("Could not read the program file.") {
        val resolver = getApplication<Application>().contentResolver
        val document = withContext(Dispatchers.IO) {
            val input = resolver.openInputStream(uri) ?: throw IOException("Could not open document")
            val text = input.use { it.readProgramText() }
            ProgramJson.decode(text.removePrefix("\uFEFF"))
        }
        editProgramDraft(ProgramImportDraft(document))
        navigate(AppScreen.PROGRAM_IMPORT)
    }

    fun exportProgram(uri: Uri) = transferDocument("Could not write the program file.") {
        val resolver = getApplication<Application>().contentResolver
        val program = applicationCore.programs.exportProgram()
        withContext(Dispatchers.IO) {
            val bytes = ProgramJson.encode(program).toByteArray(Charsets.UTF_8)
            checkProgramSize(bytes.size)
            val output = resolver.openOutputStream(uri, "wt") ?: throw IOException("Could not open document")
            output.use { it.write(bytes) }
        }
        state = state.copy(notice = "Program exported.")
    }

    fun editProgramDraft(draft: ProgramImportDraft) {
        programReview = ProgramReview(
            draft,
            applicationCore.programs.preview(draft.selectedProgram(), draft.actions, draft.separateExerciseKeys),
            applicationCore.listExercises(includeArchived = true),
            applicationCore.listWorkouts(includeArchived = true),
        )
    }

    fun cancelProgramPreview() {
        programReview = null
        navigate(AppScreen.PLANS)
    }

    fun importReviewedProgram() {
        val review = programReview ?: return
        try {
            val imported = applicationCore.programs.importProgram(
                review.draft.selectedProgram(),
                review.draft.actions,
                allowScheduleOverlap = review.preview.scheduleOverlaps.isNotEmpty(),
                reviewed = review.preview,
                createSeparately = review.draft.separateExerciseKeys,
            )
            cancelProgramPreview()
            refresh()
            state = state.copy(notice = "Imported ${imported.workoutCount} workouts and ${imported.newExerciseCount} new exercises.")
        } catch (error: WorkoutException) {
            editProgramDraft(review.draft)
            state = state.copy(error = error.message)
        } catch (_: SQLiteException) {
            state = state.copy(error = "Could not save the program. Try importing again.")
        }
    }

    private fun transferDocument(fileError: String, action: suspend () -> Unit) {
        if (programTransferRunning) return
        programTransferRunning = true
        viewModelScope.launch {
            try {
                action()
            } catch (error: WorkoutException) {
                state = state.copy(error = error.message)
            } catch (_: IOException) {
                state = state.copy(error = fileError)
            } catch (_: SecurityException) {
                state = state.copy(error = fileError)
            } catch (_: SQLiteException) {
                state = state.copy(error = "Could not read local plans.")
            } finally {
                programTransferRunning = false
            }
        }
    }

    fun createExercise(
        name: String,
        sets: Int,
        reps: Int,
        weightLb: Double,
        increaseLb: Double,
        decreaseLb: Double,
        targetType: ExerciseTargetType = ExerciseTargetType.REPS,
        durationSeconds: Int = DEFAULT_DURATION_SECONDS,
        maxReps: Int? = null,
        targetSide: TargetSide = TargetSide.BILATERAL,
        progression: Progression? = null,
    ) = runAction {
        applicationCore.createExercise(
            name, sets, reps, weightLb, increaseLb, decreaseLb, targetType, durationSeconds, maxReps, targetSide, progression,
        )
        navigate(AppScreen.PLANS)
    }

    fun updateExercise(exercise: Exercise) = runAction {
        applicationCore.updateExercise(
            exercise.id, exercise.name, exercise.setCount, exercise.repCount, exercise.currentWeightLb,
            exercise.increaseLb, exercise.decreaseLb, exercise.targetType, exercise.durationSeconds,
            exercise.maxRepCount, exercise.targetSide, exercise.progression, replaceProgression = true,
        )
        navigate(AppScreen.PLANS)
    }

    fun setMovementLadder(id: String, rungs: List<MovementRung>) = runAction {
        applicationCore.setMovementLadder(id, rungs)
    }

    fun selectEasierMovement(id: String, rung: Int) = runAction {
        applicationCore.selectEasierMovement(id, rung)
    }

    fun selectEasierSessionMovement(sessionId: String, entryId: String, rung: Int) = runAction {
        applicationCore.selectEasierSessionMovement(sessionId, entryId, rung)
    }

    fun updateSessionExercise(sessionId: String, entryId: String, targets: Exercise) = runAction {
        applicationCore.updateSessionExercise(sessionId, entryId, targets)
        navigate(AppScreen.ACTIVE_SESSION)
    }

    fun createWorkout(name: String): String? {
        var id: String? = null
        runAction { id = applicationCore.createWorkout(name).id }
        return id
    }

    fun updateWorkout(id: String, name: String): Boolean = runAction {
        applicationCore.updateWorkout(id, name)
    }

    fun archiveExercise(id: String): Boolean = runAction { applicationCore.archiveExercise(id) }

    fun archiveWorkout(id: String): Boolean = runAction { applicationCore.archiveWorkout(id) }

    fun addExercise(workoutId: String, exerciseId: String) = runAction { applicationCore.addExerciseToWorkout(workoutId, exerciseId) }

    fun removeExercise(workoutId: String, exerciseId: String) = runAction { applicationCore.removeExerciseFromWorkout(workoutId, exerciseId) }

    fun reorderExercises(workoutId: String, exerciseIds: List<String>): Boolean = runAction {
        applicationCore.reorderWorkoutExercises(workoutId, exerciseIds)
    }

    fun assignDays(workoutId: String, days: Set<DayOfWeek>) = runAction { applicationCore.assignWorkoutToDays(workoutId, days) }

    fun startSession(workoutId: String, substitutions: Map<String, String> = emptyMap(), additionalExerciseIds: List<String> = emptyList()): Boolean = runAction {
        applicationCore.startSession(workoutId, substitutions = substitutions, additionalExerciseIds = additionalExerciseIds)
        navigate(AppScreen.ACTIVE_SESSION)
    }

    fun markExercise(sessionId: String, plannedExerciseId: String, outcome: ExerciseOutcome, note: String, upperRepTargetReached: Boolean?) = runAction {
        applicationCore.recordExerciseOutcome(sessionId, plannedExerciseId, outcome, note, upperRepTargetReached)
    }

    fun setKeepNextTargetUnchanged(sessionId: String, entryId: String, keepUnchanged: Boolean) = runAction {
        applicationCore.setKeepNextTargetUnchanged(sessionId, entryId, keepUnchanged)
    }

    fun addSessionExercise(sessionId: String, exerciseId: String): Boolean = runAction {
        applicationCore.addExerciseToSession(sessionId, exerciseId)
    }

    fun removeSessionExercise(sessionId: String, sessionExerciseId: String): Boolean = runAction {
        applicationCore.removeExerciseFromSession(sessionId, sessionExerciseId)
    }

    fun setSessionNote(sessionId: String, note: String) = runAction { applicationCore.setSessionNote(sessionId, note) }

    fun finishSession(sessionId: String, note: String, advanceMovementEntryIds: Set<String>) = runAction {
        applicationCore.finishSession(sessionId, note, advanceMovementEntryIds)
        navigate(AppScreen.TODAY)
    }

    fun cancelSession(sessionId: String) = runAction {
        applicationCore.cancelSession(sessionId)
        navigate(AppScreen.TODAY)
    }

    fun clearMessage() {
        state = state.copy(error = null, notice = null)
    }

    override fun onCleared() {
        executor.close()
        super.onCleared()
    }

    private fun runAction(action: () -> Unit): Boolean {
        try {
            action()
            refresh()
            return true
        } catch (error: WorkoutException) {
            state = state.copy(error = error.message)
        } catch (error: IllegalArgumentException) {
            state = state.copy(error = error.message ?: "Invalid input")
        }
        return false
    }
}

private const val MAX_PROGRAM_BYTES = 2 * 1024 * 1024

private fun checkProgramSize(size: Int) {
    if (size > MAX_PROGRAM_BYTES) throw WorkoutException("program_size", "Program files must be 2 MB or smaller.")
}

private fun InputStream.readProgramText(): String {
    val bytes = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = read(buffer)
        if (count == -1) break
        checkProgramSize(bytes.size() + count)
        bytes.write(buffer, 0, count)
    }
    return Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
}
