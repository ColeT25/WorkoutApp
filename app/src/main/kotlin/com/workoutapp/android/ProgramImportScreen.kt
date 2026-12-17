package com.workoutapp.android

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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.workoutapp.core.Exercise
import com.workoutapp.core.ProgramExercise
import com.workoutapp.core.ProgramExerciseAction
import com.workoutapp.core.ProgramExercisePreview
import com.workoutapp.core.ProgramTarget
import com.workoutapp.core.ProgramWorkout
import com.workoutapp.core.differencesFrom
import java.time.DayOfWeek

@Composable
internal fun ProgramImportScreen(
    review: ProgramReview,
    localExercises: List<Exercise>,
    onChange: (ProgramImportDraft) -> Unit,
    onImport: () -> Unit,
) {
    val (draft, preview) = review
    val program = draft.program
    val exercisePreviews = preview.exercises.associateBy { it.key }
    val exerciseNames = program.exercises.associate { exercise ->
        exercise.key to (exercisePreviews.getValue(exercise.key).reusedExercise?.name ?: exercise.name)
    }
    var editingExercise by rememberSaveable { mutableStateOf<String?>(null) }
    var mappingExercise by rememberSaveable { mutableStateOf<String?>(null) }
    var editingWorkout by rememberSaveable { mutableStateOf<Int?>(null) }

    fun setAction(key: String, action: ProgramExerciseAction?) {
        val actions = if (action == null) draft.actions - key else draft.actions + (key to action)
        onChange(draft.copy(actions = actions))
    }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text("${preview.newExerciseCount} new exercises · ${preview.reusedExerciseCount} reused · ${preview.workoutCount} workouts")
            }
            if (preview.problems.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Resolve before importing", style = MaterialTheme.typography.titleMedium)
                        preview.problems.forEach { Text(it.message, color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            if (preview.scheduleOverlaps.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Overlapping weekdays", style = MaterialTheme.typography.titleMedium)
                        preview.scheduleOverlaps.forEach { overlap ->
                            val label = overlap.day.name.lowercase().replaceFirstChar(Char::uppercaseChar)
                            Text(label, style = MaterialTheme.typography.labelLarge)
                            if (overlap.existingWorkouts.isNotEmpty()) {
                                Text("Existing · ${overlap.existingWorkouts.joinToString()}")
                            }
                            Text("Incoming · ${overlap.incomingWorkouts.joinToString()}")
                        }
                    }
                }
            }
            item { Text("Exercises", style = MaterialTheme.typography.titleLarge) }
            items(program.exercises, key = { "exercise:${it.key}" }) { exercise ->
                val resolution = exercisePreviews.getValue(exercise.key)
                ImportExerciseCard(
                    exercise = exercise,
                    exerciseNames = exerciseNames,
                    resolution = resolution,
                    canMap = localExercises.isNotEmpty(),
                    onEdit = { editingExercise = exercise.key },
                    onMap = { mappingExercise = exercise.key },
                    onToggleSkip = {
                        setAction(exercise.key, if (resolution.skipped) null else ProgramExerciseAction.Skip)
                    },
                )
            }
            item { Text("Workouts", style = MaterialTheme.typography.titleLarge) }
            items(program.workouts.size) { index ->
                val workout = program.workouts[index]
                val skipped = index in draft.skippedWorkouts
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(workout.name.ifBlank { "Unnamed workout" }, style = MaterialTheme.typography.titleMedium)
                        Text(workout.days.joinToString().ifEmpty { "No days assigned" })
                        Text(workout.exerciseKeys.joinToString(" → ") { exerciseNames[it] ?: it }.ifEmpty { "No exercises" })
                        Row {
                            TextButton(onClick = { editingWorkout = index }, enabled = !skipped) { Text("Edit") }
                            TextButton(onClick = {
                                val indices = if (skipped) draft.skippedWorkouts - index else draft.skippedWorkouts + index
                                onChange(draft.copy(skippedWorkouts = indices))
                            }) { Text(if (skipped) "Restore" else "Skip") }
                        }
                    }
                }
            }
        }
        Button(
            onClick = onImport,
            enabled = preview.problems.isEmpty() && preview.newExerciseCount + preview.workoutCount > 0,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).fillMaxWidth(),
        ) {
            Text(if (preview.scheduleOverlaps.isEmpty()) "Import program" else "Import with overlaps")
        }
    }

    program.exercises.firstOrNull { it.key == editingExercise }?.let { exercise ->
        EditProgramExercise(exercise, onClose = { editingExercise = null }) { updated ->
            val exercises = program.exercises.map { if (it.key == updated.key) updated else it }
            onChange(draft.copy(program = program.copy(exercises = exercises), actions = draft.actions - exercise.key))
            editingExercise = null
        }
    }
    program.exercises.firstOrNull { it.key == mappingExercise }?.let { exercise ->
        MapProgramExercise(
            incoming = exercise,
            options = localExercises,
            onClose = { mappingExercise = null },
            onChoose = { local ->
                setAction(exercise.key, local?.let { ProgramExerciseAction.Reuse(it.id) })
                mappingExercise = null
            },
        )
    }
    editingWorkout?.let { index ->
        EditProgramWorkout(
            workout = program.workouts[index],
            exerciseNames = exerciseNames,
            skippedKeys = preview.exercises.filter { it.skipped }.map { it.key }.toSet(),
            onClose = { editingWorkout = null },
        ) { updated ->
            val workouts = program.workouts.toMutableList().apply { set(index, updated) }
            onChange(draft.copy(program = program.copy(workouts = workouts)))
            editingWorkout = null
        }
    }
}

@Composable
private fun ImportExerciseCard(
    exercise: ProgramExercise,
    exerciseNames: Map<String, String>,
    resolution: ProgramExercisePreview,
    canMap: Boolean,
    onEdit: () -> Unit,
    onMap: () -> Unit,
    onToggleSkip: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(exercise.name.ifBlank { "Unnamed exercise" }, style = MaterialTheme.typography.titleMedium)
            val ladder = exercise.movementLadder
            if (ladder == null) {
                Text("${exercise.sets} sets × ${exercise.target.description()} · ${exercise.startingWeightLb} lb")
                Text("+${exercise.increaseLb} lb / −${exercise.decreaseLb} lb")
            } else {
                Text("Movement ladder")
                ladder.rungs.forEachIndexed { index, rung ->
                    val movement = exerciseNames[rung.exerciseKey] ?: rung.exerciseKey
                    val current = if (index == ladder.currentRung) " · Current rung" else ""
                    Text("${index + 1}. $movement · ${rung.sets} sets × ${rung.target.description()}$current")
                }
            }
            val match = resolution.nameMatch
            val reused = resolution.reusedExercise
            when {
                resolution.skipped -> Text("Skipped")
                reused != null -> Text("Reuse ${reused.name}")
                match?.archived == true -> Text("Name matches archived exercise ${match.name}")
                match != null -> Text("Name matches existing exercise ${match.name}")
                else -> Text("Create a new exercise")
            }
            if (!resolution.skipped) {
                resolution.differences.forEach { difference ->
                    Text("${difference.field} · incoming ${difference.incoming} · existing ${difference.existing}")
                }
            }
            Row {
                TextButton(onClick = onEdit, enabled = !resolution.skipped) { Text("Edit") }
                TextButton(onClick = onMap, enabled = canMap && !resolution.skipped) { Text("Map") }
                TextButton(onClick = onToggleSkip) { Text(if (resolution.skipped) "Restore" else "Skip") }
            }
        }
    }
}

@Composable
private fun MapProgramExercise(
    incoming: ProgramExercise,
    options: List<Exercise>,
    onClose: () -> Unit,
    onChoose: (Exercise?) -> Unit,
) {
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = options.firstOrNull { it.id == selectedId }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Map to an existing exercise") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                if (selected == null) {
                    options.forEach { exercise ->
                        TextButton(onClick = { selectedId = exercise.id }) { Text(exercise.name) }
                    }
                    TextButton(onClick = { onChoose(null) }) { Text("Use automatic matching") }
                } else {
                    Text(selected.name, style = MaterialTheme.typography.titleMedium)
                    val differences = incoming.differencesFrom(selected)
                    if (differences.isEmpty()) Text("Planning settings match.")
                    differences.forEach {
                        Text("${it.field} · incoming ${it.incoming} · existing ${it.existing}")
                    }
                    TextButton(onClick = { selectedId = null }) { Text("Choose another exercise") }
                }
            }
        },
        confirmButton = {
            if (selected != null) TextButton(onClick = { onChoose(selected) }) { Text("Reuse exercise") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable
private fun EditProgramExercise(exercise: ProgramExercise, onClose: () -> Unit, onSave: (ProgramExercise) -> Unit) {
    var name by rememberSaveable { mutableStateOf(exercise.name) }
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
    var increase by rememberSaveable { mutableStateOf(exercise.increaseLb.toString()) }
    var decrease by rememberSaveable { mutableStateOf(exercise.decreaseLb.toString()) }

    val setCount = sets.toIntOrNull()?.takeIf { it > 0 }
    val targetAmount = (if (isTimed) seconds else reps).toIntOrNull()?.takeIf { it > 0 }
    val upperTarget = maxReps.toIntOrNull()
    val validRange = !isRange || (targetAmount != null && upperTarget != null && upperTarget > targetAmount)
    val startingWeight = weight.nonnegativeAmount()
    val increaseAmount = increase.nonnegativeAmount()
    val decreaseAmount = decrease.nonnegativeAmount()
    val valid = name.isNotBlank() && setCount != null && targetAmount != null &&
        validRange && startingWeight != null && increaseAmount != null && decreaseAmount != null

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Edit incoming exercise") },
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
                ImportNumberField("Increase (lb)", increase, { increase = it }, KeyboardType.Decimal)
                ImportNumberField("Decrease (lb)", decrease, { decrease = it }, KeyboardType.Decimal)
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
                        increaseLb = checkNotNull(increaseAmount),
                        decreaseLb = checkNotNull(decreaseAmount),
                    ))
                },
            ) { Text("Apply edits") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable
private fun EditProgramWorkout(
    workout: ProgramWorkout,
    exerciseNames: Map<String, String>,
    skippedKeys: Set<String>,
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
                keys.forEachIndexed { index, key ->
                    val exerciseName = exerciseNames[key] ?: key
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(exerciseName, modifier = Modifier.weight(1f))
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
                enabled = name.isNotBlank(),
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
