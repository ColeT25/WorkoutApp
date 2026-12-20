package com.workoutapp.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.workoutapp.core.ExerciseTargetType
import com.workoutapp.core.progressionLabel
import com.workoutapp.core.Exercise
import com.workoutapp.core.ProgramExercise
import com.workoutapp.core.ProgramExerciseAction
import com.workoutapp.core.ProgramExercisePreview
import com.workoutapp.core.ProgramScheduleOverlap
import com.workoutapp.core.ProgramTarget
import com.workoutapp.core.ProgramWorkout
import com.workoutapp.core.targetDescription
import java.time.DayOfWeek

@Composable
internal fun ProgramImportScreen(
    review: ProgramReview,
    onChange: (ProgramImportDraft) -> Unit,
    onImport: () -> Unit,
) {
    val (draft, preview, phoneExercises, phoneWorkouts) = review
    val program = draft.program
    val resolutions = preview.exercises.associateBy { it.key }
    val exerciseNames = program.exercises.associate { exercise ->
        exercise.key to (resolutions.getValue(exercise.key).reusedExercise?.name ?: exercise.displayName())
    }
    val exerciseIssues = preview.problems.filter { it.exerciseKey != null }.groupBy { it.exerciseKey }
    val selectedIndices = draft.selectedWorkoutIndices
    val workoutIssues = preview.problems.filter { it.workoutIndex != null }
        .groupBy { selectedIndices[checkNotNull(it.workoutIndex)] }
    val skippedExercises = program.exercises.filter { resolutions.getValue(it.key).skipped }
    val skippedKeys = skippedExercises.map { it.key }.toSet()
    val needsExerciseDecision = program.exercises.filter { it.key in exerciseIssues }
    val readyExercises = program.exercises.filter { it.key !in exerciseIssues && it.key !in skippedKeys }
    val readyWorkouts = selectedIndices.filterNot { it in workoutIssues }
    val canConfirm = preview.problems.isEmpty() && preview.newExerciseCount + preview.workoutCount > 0

    val previewScroll = rememberLazyListState()
    var choosingExercise by rememberSaveable { mutableStateOf<String?>(null) }
    var choosingPhoneExercise by rememberSaveable { mutableStateOf(false) }
    var phoneChoice by rememberSaveable { mutableStateOf<String?>(null) }
    var editingExercise by rememberSaveable { mutableStateOf<String?>(null) }
    var editingCopy by rememberSaveable { mutableStateOf(false) }
    var editingWorkout by rememberSaveable { mutableStateOf<Int?>(null) }
    var confirming by rememberSaveable { mutableStateOf(false) }

    fun closeExercise() {
        choosingExercise = null
        choosingPhoneExercise = false
        phoneChoice = null
    }

    fun setAction(key: String, action: ProgramExerciseAction?) {
        val actions = if (action == null) draft.actions - key else draft.actions + (key to action)
        onChange(draft.copy(actions = actions, separateExerciseKeys = draft.separateExerciseKeys - key))
        closeExercise()
    }

    fun saveExercise(exercise: ProgramExercise, separate: Boolean) {
        val exercises = program.exercises.map { if (it.key == exercise.key) exercise else it }
        val separateKeys = if (separate) draft.separateExerciseKeys + exercise.key else draft.separateExerciseKeys - exercise.key
        onChange(draft.copy(
            program = program.copy(exercises = exercises),
            actions = draft.actions - exercise.key,
            separateExerciseKeys = separateKeys,
        ))
        closeExercise()
    }

    fun toggleWorkoutSkip(index: Int) {
        val skipped = if (index in draft.skippedWorkouts) draft.skippedWorkouts - index else draft.skippedWorkouts + index
        onChange(draft.copy(skippedWorkouts = skipped))
    }

    val resolving = program.exercises.firstOrNull { it.key == choosingExercise }
    BackHandler(confirming || resolving != null) {
        if (confirming) confirming = false else closeExercise()
    }

    when {
        confirming && canConfirm -> ConfirmProgramImport(
            review = review,
            skippedExercises = skippedExercises,
            onBack = { confirming = false },
            onConfirm = {
                confirming = false
                onImport()
            },
        )
        resolving != null -> {
            val resolution = resolutions.getValue(resolving.key)
            val existing = phoneExercises.firstOrNull { it.id == phoneChoice }
                ?: resolution.reusedExercise ?: resolution.nameMatch
            val usedBy = phoneWorkouts.filter { workout ->
                workout.exercises.any { ref -> ref.exerciseId == existing?.id }
            }.map { if (it.archived) "${it.name} (archived)" else it.name }
            val incomingWorkouts = selectedIndices.map { program.workouts[it] }.filter { resolving.key in it.exerciseKeys }
            val canKeepCopy = existing != null || exerciseIssues[resolving.key].orEmpty().any { it.code == "duplicate_exercise" }
            val separateName = if (canKeepCopy) separateExerciseName(resolving, program.exercises, phoneExercises) else null
            ExerciseDecision(
                incoming = resolving,
                existing = existing,
                onPhoneNames = phoneExercises.associate { it.id to it.name },
                incomingNames = exerciseNames,
                phoneWorkouts = usedBy,
                incomingWorkouts = incomingWorkouts,
                issues = exerciseIssues[resolving.key].orEmpty().filterNot { it.code == "duplicate_exercise" }.map { it.message },
                separateName = separateName,
                onBack = ::closeExercise,
                onReuse = { existing?.let { setAction(resolving.key, ProgramExerciseAction.Reuse(it.id)) } },
                onKeepBoth = { separateName?.let { saveExercise(resolving.copy(name = it), separate = true) } },
                onEdit = {
                    editingCopy = canKeepCopy || resolving.key in draft.separateExerciseKeys
                    editingExercise = resolving.key
                },
                onSkip = { setAction(resolving.key, ProgramExerciseAction.Skip) },
                onChooseAnother = if (phoneExercises.any { !it.archived && it.id != existing?.id }) {
                    { choosingPhoneExercise = true }
                } else null,
                onUseAutomatic = if (resolving.key in draft.actions || resolving.key in draft.separateExerciseKeys) {
                    { setAction(resolving.key, null) }
                } else null,
            )
        }
        else -> Column(Modifier.fillMaxSize()) {
            LazyColumn(
                state = previewScroll,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { Text("Review what will be added before you import.") }
                item { Text("Needs a decision", style = MaterialTheme.typography.titleLarge) }
                if (preview.problems.isEmpty()) item { Text("All decisions are complete.") }
                preview.problems.filter { it.exerciseKey == null && it.workoutIndex == null }.forEach { issue ->
                    item { Text(issue.message, color = MaterialTheme.colorScheme.error) }
                }
                items(needsExerciseDecision, key = { "exercise:${it.key}" }) { exercise ->
                    val issue = exerciseIssues.getValue(exercise.key).first()
                    val details = when (issue.code) {
                        "duplicate_exercise" -> if (resolutions.getValue(exercise.key).nameMatch != null) {
                            "An exercise on this phone already has this name."
                        } else {
                            "Another incoming exercise already has this name."
                        }
                        else -> issue.message
                    }
                    ReviewItem(exercise.displayName(), details, action = "Review ${exercise.displayName()}") {
                        choosingExercise = exercise.key
                    }
                }
                items(workoutIssues.keys.toList(), key = { "workout:$it" }) { index ->
                    val workout = program.workouts[index]
                    ReviewItem(
                        title = workout.displayName(),
                        detail = workoutIssues.getValue(index).joinToString("\n") { it.message },
                        action = "Edit ${workout.displayName()}",
                        onSkip = { toggleWorkoutSkip(index) },
                        onAction = { editingWorkout = index },
                    )
                }
                item { Text("Ready to import", style = MaterialTheme.typography.titleLarge) }
                if (readyExercises.isEmpty() && readyWorkouts.isEmpty()) item { Text("No items are ready yet.") }
                items(readyExercises, key = { "exercise:${it.key}" }) { exercise ->
                    val resolution = resolutions.getValue(exercise.key)
                    ReadyExercise(
                        exercise, resolution, exerciseNames,
                        separate = exercise.key in draft.separateExerciseKeys,
                        onOptions = { choosingExercise = exercise.key },
                    )
                }
                items(readyWorkouts, key = { "workout:$it" }) { index ->
                    val workout = program.workouts[index]
                    val days = workout.days.joinToString { it.weekdayLabel() }.ifEmpty { "No days assigned" }
                    val order = workout.exerciseKeys.joinToString(" → ") { exerciseNames[it] ?: it }.ifEmpty { "No exercises" }
                    ReviewItem(
                        title = workout.displayName(),
                        detail = "$days\n$order",
                        action = "Edit ${workout.displayName()}",
                        onSkip = { toggleWorkoutSkip(index) },
                        onAction = { editingWorkout = index },
                    )
                }
                if (preview.scheduleOverlaps.isNotEmpty()) {
                    item { ScheduleOverlaps(preview.scheduleOverlaps) }
                }
                if (skippedExercises.isNotEmpty() || draft.skippedWorkouts.isNotEmpty()) {
                    item { Text("Skipped", style = MaterialTheme.typography.titleLarge) }
                }
                items(skippedExercises, key = { "exercise:${it.key}" }) { exercise ->
                    ReviewItem(exercise.displayName(), "Exercise", action = "Restore ${exercise.displayName()}") {
                        setAction(exercise.key, null)
                    }
                }
                items(draft.skippedWorkouts.sorted(), key = { "workout:$it" }) { index ->
                    val name = program.workouts[index].displayName()
                    ReviewItem(name, "Workout", action = "Restore $name") { toggleWorkoutSkip(index) }
                }
            }
            Button(
                onClick = { confirming = true },
                enabled = canConfirm,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).fillMaxWidth(),
            ) { Text("Review import summary") }
        }
    }

    if (choosingPhoneExercise) {
        AlertDialog(
            onDismissRequest = { choosingPhoneExercise = false },
            title = { Text("Choose an exercise on this phone") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    phoneExercises.filterNot { it.archived }.forEach { exercise ->
                        TextButton(onClick = {
                            phoneChoice = exercise.id
                            choosingPhoneExercise = false
                        }) { Text(exercise.name) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosingPhoneExercise = false }) { Text("Back") } },
        )
    }
    program.exercises.firstOrNull { it.key == editingExercise }?.let { exercise ->
        EditProgramExercise(
            exercise,
            copyName = if (editingCopy) separateExerciseName(exercise, program.exercises, phoneExercises) else null,
            onClose = { editingExercise = null },
        ) { updated ->
            saveExercise(updated, separate = editingCopy)
            editingExercise = null
        }
    }
    editingWorkout?.let { index ->
        EditProgramWorkout(
            workout = program.workouts[index],
            exerciseNames = exerciseNames,
            skippedKeys = skippedKeys,
            requiresExercise = index in draft.workoutsWithExercises,
            onClose = { editingWorkout = null },
        ) { updated ->
            val workouts = program.workouts.toMutableList().apply { set(index, updated) }
            onChange(draft.copy(program = program.copy(workouts = workouts)))
            editingWorkout = null
        }
    }
}

@Composable
private fun ReviewItem(
    title: String,
    detail: String,
    action: String,
    onSkip: (() -> Unit)? = null,
    onAction: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodyMedium)
            Row {
                TextButton(onClick = onAction) { Text(action) }
                if (onSkip != null) {
                    TextButton(onClick = onSkip) { Text("Skip $title") }
                }
            }
        }
    }
}

@Composable
private fun ReadyExercise(
    exercise: ProgramExercise,
    resolution: ProgramExercisePreview,
    exerciseNames: Map<String, String>,
    separate: Boolean,
    onOptions: () -> Unit,
) {
    val reused = resolution.reusedExercise
    val action = when {
        reused != null -> "Use existing ${reused.name}"
        separate -> "Create a separate copy"
        else -> "Create a new exercise"
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Text(exercise.displayName(), style = MaterialTheme.typography.titleMedium)
            Text(action, color = MaterialTheme.colorScheme.primary)
            val ladder = exercise.movementLadder
            if (ladder != null) {
                Text("Movement ladder")
                ladder.rungs.forEachIndexed { index, rung ->
                    val name = exerciseNames[rung.exerciseKey] ?: rung.exerciseKey
                    Text(rungLabel(index, name, rung.sets, rung.target, ladder.currentRung))
                }
            } else if (reused != null) {
                Text("${reused.setCount} sets × ${reused.targetLabel()} · ${reused.currentWeightLb.weightLabel()}")
            } else {
                Text("${exercise.sets} sets × ${exercise.target.description()} · ${exercise.startingWeightLb.weightLabel()}")
            }
            TextButton(onClick = onOptions) { Text("Options for ${exercise.displayName()}") }
        }
    }
}

@Composable
private fun ExerciseDecision(
    incoming: ProgramExercise,
    existing: Exercise?,
    onPhoneNames: Map<String, String>,
    incomingNames: Map<String, String>,
    phoneWorkouts: List<String>,
    incomingWorkouts: List<ProgramWorkout>,
    issues: List<String>,
    separateName: String?,
    onBack: () -> Unit,
    onReuse: () -> Unit,
    onKeepBoth: () -> Unit,
    onEdit: () -> Unit,
    onSkip: () -> Unit,
    onChooseAnother: (() -> Unit)?,
    onUseAutomatic: (() -> Unit)?,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { TextButton(onClick = onBack) { Text("Back to preview") } }
        item { Text(incoming.displayName(), style = MaterialTheme.typography.headlineSmall) }
        item {
            ExerciseComparison(incoming, existing, onPhoneNames, incomingNames)
        }
        if (existing != null) {
            item {
                Text(
                    if (phoneWorkouts.isEmpty()) "No workouts on this phone use ${existing.name}."
                    else "Used on this phone by ${phoneWorkouts.joinToString()}.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        items(issues) {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        if (existing != null && !existing.archived) {
            item {
                val target = existing.choiceTarget(onPhoneNames)
                val effect = if (incomingWorkouts.isEmpty()) {
                    "Reuse ${existing.name} $target. No existing workouts will change."
                } else {
                    val names = incomingWorkouts.joinToString { it.displayName() }
                    val verb = if (incomingWorkouts.size == 1) "uses" else "use"
                    "$names $verb ${existing.name} $target. No existing workouts will change."
                }
                DecisionOption("Use my existing exercise", effect, onReuse)
            }
        }
        if (separateName != null) {
            item {
                DecisionOption(
                    "Keep both",
                    "Create $separateName ${incoming.choiceTarget(incomingNames)}. No existing workouts will change.",
                    onKeepBoth,
                )
            }
        }
        item { TextButton(onClick = onEdit) { Text(if (separateName == null) "Edit incoming exercise" else "Edit before keeping both") } }
        item {
            val emptyWorkouts = incomingWorkouts.filter { workout -> workout.exerciseKeys.all { it == incoming.key } }
            val effect = when {
                emptyWorkouts.isNotEmpty() -> {
                    val names = emptyWorkouts.joinToString { it.displayName() }
                    "Before importing, add or restore an exercise for $names, or skip the workout."
                }
                incomingWorkouts.isNotEmpty() -> {
                    val names = incomingWorkouts.joinToString { it.displayName() }
                    "Remove or restore this exercise in $names before importing."
                }
                else -> "Leave this exercise out of the import."
            }
            DecisionOption("Skip exercise", effect, onSkip)
        }
        if (onChooseAnother != null) item { TextButton(onClick = onChooseAnother) { Text("Choose a different existing exercise") } }
        if (onUseAutomatic != null) item { TextButton(onClick = onUseAutomatic) { Text("Use automatic matching") } }
    }
}

@Composable
private fun DecisionOption(title: String, consequence: String, onClick: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 8.dp, end = 12.dp, bottom = 10.dp)) {
            TextButton(onClick = onClick) { Text(title) }
            Text(consequence, modifier = Modifier.padding(start = 4.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ExerciseComparison(
    incoming: ProgramExercise,
    existing: Exercise?,
    onPhoneNames: Map<String, String>,
    incomingNames: Map<String, String>,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("On this phone", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Text("Incoming", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            }
            HorizontalDivider()
            ComparisonRow(
                existing?.let { if (it.archived) "${it.name} (archived)" else it.name } ?: "No matching exercise",
                incoming.displayName(),
                differs = existing != null && existing.name != incoming.name.trim(),
            )
            ComparisonRow(existing?.let { "${it.setCount} sets × ${it.targetLabel()}" }, "${incoming.sets} sets × ${incoming.target.description()}")
            ComparisonRow(existing?.currentWeightLb?.weightLabel(), incoming.startingWeightLb.weightLabel())
            ComparisonRow(
                existing?.let { "+${it.increaseLb.weightLabel()} / −${it.decreaseLb.weightLabel()}" },
                "+${incoming.increaseLb.weightLabel()} / −${incoming.decreaseLb.weightLabel()}",
            )
            val localLadder = existing?.movementLadder
            val incomingLadder = incoming.movementLadder
            if (localLadder != null || incomingLadder != null || existing?.progression != null || incoming.progression != null) {
                ComparisonRow(
                    existing?.let { progressionLabel(localLadder != null, it.progression) },
                    progressionLabel(incomingLadder != null, incoming.progression),
                )
                repeat(maxOf(localLadder?.rungs?.size ?: 0, incomingLadder?.rungs?.size ?: 0)) { index ->
                    val localRung = localLadder?.rungs?.getOrNull(index)
                    val incomingRung = incomingLadder?.rungs?.getOrNull(index)
                    ComparisonRow(
                        localRung?.let { rungLabel(index, onPhoneNames[it.exerciseId] ?: it.exerciseId, it.sets, it.target, localLadder.currentRung) },
                        incomingRung?.let { rungLabel(index, incomingNames[it.exerciseKey] ?: it.exerciseKey, it.sets, it.target, incomingLadder.currentRung) } ?: "—",
                        differs = existing != null && (localRung == null || incomingRung == null ||
                            onPhoneNames[localRung.exerciseId] != incomingNames[incomingRung.exerciseKey] ||
                            localRung.sets != incomingRung.sets || localRung.target != incomingRung.target ||
                            (localLadder.currentRung == index) != (incomingLadder.currentRung == index)),
                    )
                }
            }
        }
    }
}

@Composable
private fun ComparisonRow(phone: String?, incoming: String, differs: Boolean = phone != null && phone != incoming) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val weight = if (differs) FontWeight.Bold else FontWeight.Normal
        val color = if (differs) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
        Text(phone ?: "—", Modifier.weight(1f), color = color, fontWeight = weight, style = MaterialTheme.typography.bodyMedium)
        Text(incoming, Modifier.weight(1f), color = color, fontWeight = weight, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ConfirmProgramImport(
    review: ProgramReview,
    skippedExercises: List<ProgramExercise>,
    onBack: () -> Unit,
    onConfirm: () -> Unit,
) {
    val (draft, preview) = review
    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Text("Confirm program import", style = MaterialTheme.typography.headlineSmall) }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Reuse ${preview.reusedExerciseCount} ${noun(preview.reusedExerciseCount, "exercise")}")
                        Text("Create ${preview.newExerciseCount} ${noun(preview.newExerciseCount, "exercise")}")
                        Text("Add ${preview.workoutCount} ${noun(preview.workoutCount, "workout")}")
                        Text("Your existing exercises and workouts will stay as they are.", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (skippedExercises.isNotEmpty() || draft.skippedWorkouts.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Skipped items", style = MaterialTheme.typography.titleMedium)
                        if (skippedExercises.isNotEmpty()) Text("Exercises · ${skippedExercises.joinToString { it.displayName() }}")
                        if (draft.skippedWorkouts.isNotEmpty()) {
                            Text("Workouts · ${draft.skippedWorkouts.sorted().joinToString { draft.program.workouts[it].displayName() }}")
                        }
                    }
                }
            }
            if (preview.scheduleOverlaps.isNotEmpty()) item { ScheduleOverlaps(preview.scheduleOverlaps) }
            item { Text("Nothing is saved until you confirm.") }
        }
        Button(
            onClick = onConfirm,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp).fillMaxWidth(),
        ) { Text("Confirm import") }
        TextButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Back to preview") }
    }
}

@Composable
private fun ScheduleOverlaps(overlaps: List<ProgramScheduleOverlap>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Shared weekdays", style = MaterialTheme.typography.titleMedium)
        Text("These workouts will share a day if you confirm.")
        overlaps.forEach { overlap ->
            Text(overlap.day.name.weekdayLabel(), fontWeight = FontWeight.SemiBold)
            if (overlap.existingWorkouts.isNotEmpty()) Text("On this phone · ${overlap.existingWorkouts.joinToString()}")
            Text("Incoming · ${overlap.incomingWorkouts.joinToString()}")
        }
    }
}

private fun separateExerciseName(incoming: ProgramExercise, exercises: List<ProgramExercise>, phoneExercises: List<Exercise>): String {
    val names = phoneExercises.map { it.name } + exercises.filter { it.key != incoming.key }.map { it.name.trim() }
    val base = incoming.displayName().trim()
    if (names.none { it.equals(base, ignoreCase = true) }) return base
    return generateSequence(1) { it + 1 }.map { copyNumber ->
        if (copyNumber == 1) "$base (imported)" else "$base (imported $copyNumber)"
    }.first { candidate -> names.none { it.equals(candidate, ignoreCase = true) } }
}

private fun ProgramExercise.displayName() = name.ifBlank { "Unnamed exercise" }
private fun ProgramWorkout.displayName() = name.ifBlank { "Unnamed workout" }
private fun String.weekdayLabel() = lowercase().replaceFirstChar(Char::uppercaseChar)
private fun Double.weightLabel() = "${toString().removeSuffix(".0")} lb"
private fun Exercise.targetLabel() = targetDescription(targetType, repCount, maxRepCount, durationSeconds, targetSide)
private fun noun(count: Int, singular: String) = if (count == 1) singular else "${singular}s"

private fun Exercise.choiceTarget(movementNames: Map<String, String>): String {
    val ladder = movementLadder ?: return fixedChoiceTarget(setCount, targetLabel(), currentWeightLb)
    val rung = ladder.rungs.getOrNull(ladder.currentRung) ?: return "with its movement ladder settings"
    return ladderChoiceTarget(ladder.currentRung, movementNames[rung.exerciseId], rung.sets, rung.target)
}

private fun ProgramExercise.choiceTarget(movementNames: Map<String, String>): String {
    val ladder = movementLadder ?: return fixedChoiceTarget(sets, target.description(), startingWeightLb)
    val rung = ladder.rungs.getOrNull(ladder.currentRung) ?: return "with its movement ladder settings"
    return ladderChoiceTarget(ladder.currentRung, movementNames[rung.exerciseKey], rung.sets, rung.target)
}

private fun fixedChoiceTarget(sets: Int, target: String, weightLb: Double): String {
    val prescription = setTargetLabel(sets, target)
    return if (weightLb > 0) "for $prescription at ${weightLb.weightLabel()}" else "for $prescription"
}

private fun ladderChoiceTarget(index: Int, movement: String?, sets: Int, target: ProgramTarget): String {
    val prescription = setTargetLabel(sets, target.description())
    val details = listOfNotNull(movement, prescription).joinToString(" · ")
    return "with its current ladder rung ${index + 1} ($details)"
}

private fun setTargetLabel(sets: Int, target: String) = "$sets ${noun(sets, "set")} × $target"

private fun rungLabel(index: Int, name: String, sets: Int, target: ProgramTarget, current: Int): String {
    val label = "${index + 1}. $name · $sets sets × ${target.description()}"
    return if (index == current) "$label · Current rung" else label
}

@Composable
private fun EditProgramExercise(
    exercise: ProgramExercise,
    copyName: String?,
    onClose: () -> Unit,
    onSave: (ProgramExercise) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(copyName ?: exercise.name) }
    var sets by rememberSaveable { mutableStateOf(exercise.sets.toString()) }
    var isTimed by rememberSaveable { mutableStateOf(exercise.target is ProgramTarget.Time) }
    var isRange by rememberSaveable { mutableStateOf(exercise.target is ProgramTarget.RepRange) }
    var targetSide by rememberSaveable { mutableStateOf(exercise.target.side) }
    val range = exercise.target as? ProgramTarget.RepRange
    var reps by rememberSaveable {
        mutableStateOf((range?.minReps ?: (exercise.target as? ProgramTarget.Reps)?.reps ?: 1).toString())
    }
    var maxReps by rememberSaveable { mutableStateOf(range?.maxReps?.toString().orEmpty()) }
    var seconds by rememberSaveable { mutableStateOf((exercise.target as? ProgramTarget.Time)?.seconds?.toString() ?: "60") }
    var weight by rememberSaveable { mutableStateOf(exercise.startingWeightLb.toString()) }
    val progressionEditor = rememberProgressionEditor(exercise.progression, exercise.increaseLb, exercise.decreaseLb)

    val setCount = sets.toIntOrNull()?.takeIf { it > 0 }
    val targetAmount = (if (isTimed) seconds else reps).toIntOrNull()?.takeIf { it > 0 }
    val upperTarget = maxReps.toIntOrNull()
    val validRange = !isRange || (targetAmount != null && upperTarget != null && upperTarget > targetAmount)
    val startingWeight = weight.nonnegativeAmount()
    val progression = if (exercise.movementLadder != null && exercise.progression == null) {
        ProgressionValues(null, exercise.increaseLb, exercise.decreaseLb)
    } else progressionEditor.values()
    val valid = name.isNotBlank() && setCount != null && targetAmount != null &&
        validRange && startingWeight != null && progression != null

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (copyName == null) "Edit incoming exercise" else "Edit a separate copy") },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                ImportNumberField("Sets", sets, { sets = it }, KeyboardType.Number)
                TargetTypePicker(isTimed, isRange) { timed, ranged ->
                    isTimed = timed
                    isRange = ranged
                }
                TargetSidePicker(targetSide) { targetSide = it }
                if (isTimed) {
                    ImportNumberField("Seconds", seconds, { seconds = it }, KeyboardType.Number)
                } else {
                    ImportNumberField(if (isRange) "Minimum reps" else "Reps per set", reps, { reps = it }, KeyboardType.Number)
                    if (isRange) {
                        ImportNumberField("Maximum reps", maxReps, { maxReps = it }, KeyboardType.Number)
                    }
                }
                ImportNumberField("Starting weight (lb)", weight, { weight = it }, KeyboardType.Decimal)
                if (exercise.movementLadder == null) {
                    ProgressionEditor(
                        progressionEditor, if (isTimed) ExerciseTargetType.TIME else ExerciseTargetType.REPS, isRange,
                        weightStepLabel = "Increase (lb)", decreaseLabel = "Decrease (lb)",
                    )
                } else {
                    Text("Movement ladder")
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    val amount = checkNotNull(targetAmount)
                    onSave(exercise.copy(
                        name = name.trim(),
                        sets = checkNotNull(setCount),
                        target = when {
                            isTimed -> ProgramTarget.Time(amount, targetSide)
                            isRange -> ProgramTarget.RepRange(amount, checkNotNull(upperTarget), targetSide)
                            else -> ProgramTarget.Reps(amount, targetSide)
                        },
                        startingWeightLb = checkNotNull(startingWeight),
                        increaseLb = checkNotNull(progression).increaseLb,
                        decreaseLb = progression.decreaseLb,
                        progression = progression.rule,
                    ))
                },
            ) { Text(if (copyName == null) "Apply edits" else "Keep separate copy") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable
private fun EditProgramWorkout(
    workout: ProgramWorkout,
    exerciseNames: Map<String, String>,
    skippedKeys: Set<String>,
    requiresExercise: Boolean,
    onClose: () -> Unit,
    onSave: (ProgramWorkout) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(workout.name) }
    var keys by rememberSaveable { mutableStateOf(ArrayList(workout.exerciseKeys)) }
    var days by rememberSaveable { mutableStateOf(ArrayList(workout.days)) }

    fun move(from: Int, to: Int) {
        keys = ArrayList(keys).apply { add(to, removeAt(from)) }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Edit incoming workout") },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                Text("Weekdays", style = MaterialTheme.typography.titleSmall)
                DayOfWeek.entries.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { day ->
                            val label = day.name.take(3).lowercase().replaceFirstChar(Char::uppercaseChar)
                            FilterChip(
                                selected = day.name in days,
                                onClick = {
                                    days = ArrayList(if (day.name in days) days.filterNot { it == day.name } else days + day.name)
                                },
                                label = { Text(label) },
                            )
                        }
                    }
                }
                Text("Exercise order", style = MaterialTheme.typography.titleSmall)
                if (requiresExercise && keys.isEmpty()) {
                    Text("Add an exercise or skip this workout.", color = MaterialTheme.colorScheme.error)
                }
                keys.forEachIndexed { index, key ->
                    val exerciseName = exerciseNames[key] ?: key
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (key in skippedKeys) "$exerciseName (skipped)" else exerciseName, modifier = Modifier.weight(1f))
                        IconButton(onClick = { move(index, index - 1) }, enabled = index > 0) {
                            Icon(Icons.Default.KeyboardArrowUp, "Move $exerciseName up")
                        }
                        IconButton(onClick = { move(index, index + 1) }, enabled = index < keys.lastIndex) {
                            Icon(Icons.Default.KeyboardArrowDown, "Move $exerciseName down")
                        }
                        IconButton(onClick = { keys = ArrayList(keys).apply { removeAt(index) } }) {
                            Icon(Icons.Default.Close, "Remove $exerciseName")
                        }
                    }
                }
                exerciseNames.filterKeys { it !in keys && it !in skippedKeys }.forEach { (key, exerciseName) ->
                    TextButton(onClick = { keys = ArrayList(keys + key) }) { Text("Add $exerciseName") }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && (!requiresExercise || keys.isNotEmpty()),
                onClick = {
                    val selected = DayOfWeek.entries.filter { it.name in days }.map { it.name }
                    onSave(ProgramWorkout(name.trim(), keys, selected))
                },
            ) { Text("Apply edits") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable
private fun ImportNumberField(label: String, value: String, onChange: (String) -> Unit, keyboard: KeyboardType) {
    OutlinedTextField(
        value, onChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
    )
}

private fun String.nonnegativeAmount(): Double? = toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
