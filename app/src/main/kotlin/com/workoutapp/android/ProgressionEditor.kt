package com.workoutapp.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.workoutapp.core.ExerciseTargetType
import com.workoutapp.core.Progression

internal enum class ProgressionChoice(val label: String, val stepLabel: String, val capLabel: String) {
    WEIGHT("Weight", "Increase by (lb)", "Weight cap (lb)"),
    REPS("Reps", "Rep step", "Rep cap"),
    HOLD("Hold duration", "Hold step (sec)", "Hold cap (sec)"),
    SETS("Sets", "Set step", "Set cap"),
}

internal class ProgressionEditorState(
    private val initial: Progression?,
    val choice: MutableState<ProgressionChoice>,
    val step: MutableState<String>,
    val cap: MutableState<String>,
    val decrease: MutableState<String>,
) {
    fun values(): ProgressionValues? {
        val stepText = step.value.trim()
        val capText = cap.value.trim()
        if (choice.value == ProgressionChoice.WEIGHT) {
            val amount = stepText.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 } ?: return null
            val reduction = decrease.value.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 } ?: return null
            if (capText.isEmpty() && initial !is Progression.Weight) return ProgressionValues(null, amount, reduction)
            if (capText.isEmpty() && amount == 0.0) return ProgressionValues(null, 0.0, reduction)
            val limit = if (capText.isEmpty()) null else capText.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 } ?: return null
            if (amount <= 0.0) return null
            return ProgressionValues(Progression.Weight(amount, limit), 0.0, reduction)
        }
        val amount = stepText.toIntOrNull()?.takeIf { it > 0 } ?: return null
        val limit = if (capText.isEmpty()) null else capText.toIntOrNull()?.takeIf { it > 0 } ?: return null
        val rule = when (choice.value) {
            ProgressionChoice.REPS -> Progression.Reps(amount, limit)
            ProgressionChoice.HOLD -> Progression.HoldDuration(amount, limit)
            ProgressionChoice.SETS -> Progression.Sets(amount, limit)
            ProgressionChoice.WEIGHT -> error("Weight was handled above")
        }
        return ProgressionValues(rule, 0.0, 0.0)
    }
}

internal data class ProgressionValues(val rule: Progression?, val increaseLb: Double, val decreaseLb: Double)

@Composable
internal fun rememberProgressionEditor(
    initial: Progression?,
    increase: Double,
    decrease: Double,
): ProgressionEditorState {
    val (dimension, step, cap) = when (initial) {
        null -> Triple(ProgressionChoice.WEIGHT, increase, null)
        is Progression.Weight -> Triple(ProgressionChoice.WEIGHT, initial.step, initial.cap)
        is Progression.Reps -> Triple(ProgressionChoice.REPS, initial.step, initial.cap)
        is Progression.HoldDuration -> Triple(ProgressionChoice.HOLD, initial.step, initial.cap)
        is Progression.Sets -> Triple(ProgressionChoice.SETS, initial.step, initial.cap)
    }
    return ProgressionEditorState(
        initial,
        rememberSaveable(initial) { mutableStateOf(dimension) },
        rememberSaveable(initial) { mutableStateOf(step.toString().removeSuffix(".0")) },
        rememberSaveable(initial) { mutableStateOf(cap?.toString()?.removeSuffix(".0").orEmpty()) },
        rememberSaveable(initial) { mutableStateOf(decrease.toString().removeSuffix(".0")) },
    )
}

@Composable
internal fun ProgressionEditor(
    state: ProgressionEditorState,
    target: ExerciseTargetType,
    isRange: Boolean,
    weightStepLabel: String = "Increase by (lb)",
    decreaseLabel: String = "Decrease by (lb)",
) {
    var expanded by remember { mutableStateOf(false) }
    val selected by state.choice
    val choices = listOf(
        ProgressionChoice.WEIGHT,
        if (target == ExerciseTargetType.TIME) ProgressionChoice.HOLD else ProgressionChoice.REPS,
        ProgressionChoice.SETS,
    )
    Text("Progression", style = MaterialTheme.typography.titleMedium)
    Box {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Progression dimension · ${selected.label}")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEach { choice ->
                DropdownMenuItem(text = { Text(choice.label) }, onClick = {
                    if (selected != choice) {
                        state.choice.value = choice
                        state.step.value = if (choice == ProgressionChoice.WEIGHT) "0" else ""
                        state.cap.value = ""
                    }
                    expanded = false
                })
            }
        }
    }
    if (selected !in choices) {
        Text("Choose a progression dimension for this target type.", color = MaterialTheme.colorScheme.error)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        NumberField(
            if (selected == ProgressionChoice.WEIGHT) weightStepLabel else selected.stepLabel,
            state.step.value, { state.step.value = it }, Modifier.weight(1f),
            decimal = selected == ProgressionChoice.WEIGHT,
        )
        NumberField(
            selected.capLabel, state.cap.value, { state.cap.value = it }, Modifier.weight(1f),
            decimal = selected == ProgressionChoice.WEIGHT,
        )
    }
    Text(
        if (selected == ProgressionChoice.REPS && isRange) "Optional cap for the upper rep target. Both bounds move together."
        else "Leave the cap blank for no limit.",
        style = MaterialTheme.typography.bodySmall,
    )
    if (selected == ProgressionChoice.WEIGHT) {
        NumberField(decreaseLabel, state.decrease.value, { state.decrease.value = it }, Modifier.fillMaxWidth())
    }
}
