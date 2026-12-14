package com.workoutapp.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.workoutapp.core.Exercise
import com.workoutapp.core.MovementRung
import com.workoutapp.core.ProgramTarget
import com.workoutapp.core.TargetSide

@Composable
internal fun MovementLadderEditor(
    exercise: Exercise,
    exercises: List<Exercise>,
    onDismiss: () -> Unit,
    onSave: (List<MovementRung>) -> Boolean,
) {
    val original = exercise.movementLadder
    var rungs by remember { mutableStateOf(original?.rungs.orEmpty()) }
    var editing by remember { mutableStateOf<Int?>(null) }
    val position = editing
    val names = exercises.associate { it.id to it.name }
    if (position != null) {
        val rung = rungs.getOrNull(position)
        val used = rungs.filterIndexed { index, _ -> index != position }.map { it.exerciseId }.toSet()
        val options = exercises.filter { it.id != exercise.id && it.id !in used && it.movementLadder == null }
        RungEditor(rung, options, onDismiss = { editing = null }) { updated ->
            rungs = if (rung == null) rungs + updated else rungs.toMutableList().apply { set(position, updated) }
            editing = null
        }
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Movement ladder") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Link at least two exercises in order from easiest to hardest.")
                rungs.forEachIndexed { index, rung ->
                    val label = names[rung.exerciseId] ?: rung.exerciseId
                    val isCurrent = rung.exerciseId == original?.current?.exerciseId
                    Text("${index + 1}. $label${if (isCurrent) " · Current rung" else ""}", style = MaterialTheme.typography.titleSmall)
                    Text("${rung.sets} sets × ${rung.target.description()}")
                    Row {
                        TextButton(onClick = { editing = index }) { Text("Edit") }
                        TextButton(enabled = index > 0, onClick = {
                            rungs = rungs.toMutableList().apply { add(index - 1, removeAt(index)) }
                        }) { Text("Up") }
                        TextButton(enabled = index < rungs.lastIndex, onClick = {
                            rungs = rungs.toMutableList().apply { add(index + 1, removeAt(index)) }
                        }) { Text("Down") }
                        TextButton(onClick = { rungs = rungs.filterIndexed { position, _ -> position != index } }) { Text("Remove") }
                    }
                }
                OutlinedButton(onClick = { editing = rungs.size }) { Text("Add rung") }
                if (original != null) {
                    TextButton(onClick = { rungs = emptyList() }) { Text("Use weight progression") }
                }
            }
        },
        confirmButton = {
            val valid = rungs.size >= 2 || (rungs.isEmpty() && original != null)
            Button(enabled = valid, onClick = { if (onSave(rungs)) onDismiss() }) {
                Text(if (rungs.isEmpty() && original != null) "Save weight progression" else "Save ladder")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun RungEditor(rung: MovementRung?, exercises: List<Exercise>, onDismiss: () -> Unit, onSave: (MovementRung) -> Unit) {
    val initial = rung?.target
    var movementId by remember { mutableStateOf(rung?.exerciseId) }
    var picking by remember { mutableStateOf(rung == null) }
    var timed by remember { mutableStateOf(initial is ProgramTarget.Time) }
    var range by remember { mutableStateOf(initial is ProgramTarget.RepRange) }
    var sets by remember { mutableStateOf(rung?.sets?.toString() ?: "3") }
    var minimum by remember {
        mutableStateOf(when (initial) {
            is ProgramTarget.Reps -> initial.reps.toString()
            is ProgramTarget.RepRange -> initial.minReps.toString()
            else -> "8"
        })
    }
    var maximum by remember { mutableStateOf((initial as? ProgramTarget.RepRange)?.maxReps?.toString() ?: "12") }
    var seconds by remember { mutableStateOf((initial as? ProgramTarget.Time)?.seconds?.toString() ?: "30") }
    var side by remember { mutableStateOf(initial?.side ?: TargetSide.BILATERAL) }
    val lower = minimum.toIntOrNull()?.takeIf { it > 0 }
    val upper = maximum.toIntOrNull()
    val duration = seconds.toIntOrNull()?.takeIf { it > 0 }
    val target = when {
        timed -> duration?.let { ProgramTarget.Time(it, side) }
        range -> if (lower != null && upper != null && upper > lower) ProgramTarget.RepRange(lower, upper, side) else null
        else -> lower?.let { ProgramTarget.Reps(it, side) }
    }
    val id = movementId
    val count = sets.toIntOrNull()?.takeIf { it > 0 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (picking) "Choose movement" else "Rung target") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (picking) {
                    if (exercises.isEmpty()) Text("Create an exercise in Plans to link it here.")
                    exercises.forEach { movement ->
                        TextButton(onClick = {
                            movementId = movement.id
                            picking = false
                        }) { Text(movement.name) }
                    }
                } else {
                    OutlinedButton(onClick = { picking = true }) { Text(exercises.firstOrNull { it.id == id }?.name ?: "Choose movement") }
                    TargetTypePicker(timed, range) { isTimed, isRange ->
                        timed = isTimed
                        range = isRange
                    }
                    TargetSidePicker(side) { side = it }
                    NumberField("Sets", sets, { sets = it }, Modifier.fillMaxWidth())
                    if (timed) {
                        NumberField("Seconds per set", seconds, { seconds = it }, Modifier.fillMaxWidth())
                    } else {
                        NumberField(if (range) "Minimum reps" else "Reps", minimum, { minimum = it }, Modifier.fillMaxWidth())
                        if (range) NumberField("Maximum reps", maximum, { maximum = it }, Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = {
            if (!picking && id != null && count != null && target != null) {
                Button(onClick = { onSave(MovementRung(id, count, target)) }) { Text("Save rung") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
internal fun EasierRungDialog(
    rungs: List<MovementRung>,
    before: Int,
    exercises: List<Exercise>,
    forThisWorkout: Boolean,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Boolean,
) {
    val names = exercises.associate { it.id to it.name }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose an easier rung") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if (forThisWorkout) "Use this rung for this workout." else "Use this rung in future workouts.")
                rungs.take(before).forEachIndexed { index, rung ->
                    TextButton(onClick = { if (onSelect(index)) onDismiss() }) {
                        Text("${index + 1}. ${names[rung.exerciseId] ?: rung.exerciseId} · ${rung.sets} sets × ${rung.target.description()}")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
