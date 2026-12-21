package com.workoutapp.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.workoutapp.core.DEFAULT_DURATION_SECONDS
import com.workoutapp.core.Exercise
import com.workoutapp.core.ExerciseOutcome
import com.workoutapp.core.ExerciseTargetType
import com.workoutapp.core.SessionExercise
import com.workoutapp.core.TargetSide
import com.workoutapp.core.Workout
import com.workoutapp.core.WorkoutSession
import com.workoutapp.core.description
import com.workoutapp.core.targetDescription
import java.time.DayOfWeek
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    private val viewModel by viewModels<WorkoutViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            WorkoutAppTheme {
                WorkoutApp(viewModel)
            }
        }
    }
}

@Composable
private fun WorkoutApp(viewModel: WorkoutViewModel) {
    val state = viewModel.state
    val snackbarHostState = remember { SnackbarHostState() }

    // Keep unsaved notes and scroll position while the session editor is open.
    val sessionState = key(state.activeSession?.id) { rememberSaveableStateHolder() }
    val openProgram = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::previewProgram)
    }
    val saveProgram = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let(viewModel::exportProgram)
    }
    BackHandler(state.screen == AppScreen.PROGRAM_IMPORT, onBack = viewModel::cancelProgramPreview)

    val message = state.error ?: state.notice
    LaunchedEffect(message) {
        message?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearMessage()
        }
    }

    when (state.screen) {
        AppScreen.TODAY -> MainScaffold(viewModel, AppScreen.TODAY, snackbarHostState) { TodayScreen(state, viewModel) }
        AppScreen.PLANS -> MainScaffold(viewModel, AppScreen.PLANS, snackbarHostState) {
            PlansScreen(
                state,
                viewModel,
                onImport = { openProgram.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
                onExport = { saveProgram.launch("workout-program.json") },
            )
        }
        AppScreen.PROGRAM_IMPORT -> FormScaffold(
            snackbarHostState,
            "Review program",
            backLabel = "Cancel",
            onBack = viewModel::cancelProgramPreview,
        ) {
            viewModel.programReview?.let {
                ProgramImportScreen(it, viewModel::editProgramDraft, viewModel::importReviewedProgram)
            }
        }
        AppScreen.HISTORY -> {
            var selectedSessionId by rememberSaveable { mutableStateOf<String?>(null) }
            val listState = rememberLazyListState()
            val selectedSession = state.history.firstOrNull { it.id == selectedSessionId }
            if (selectedSession == null) {
                MainScaffold(viewModel, AppScreen.HISTORY, snackbarHostState) {
                    HistoryScreen(state.history, listState) { selectedSessionId = it }
                }
            } else {
                val closeDetail = { selectedSessionId = null }
                BackHandler(onBack = closeDetail)
                FormScaffold(snackbarHostState, "Workout details", onBack = closeDetail) {
                    HistoryDetailScreen(selectedSession)
                }
            }
        }
        AppScreen.EXERCISE_FORM -> FormScaffold(
            snackbarHostState,
            "Exercise",
            onBack = { viewModel.navigate(if (state.editingSessionExerciseId != null) AppScreen.ACTIVE_SESSION else AppScreen.PLANS) },
        ) {
            ExerciseFormScreen(state, viewModel)
        }
        AppScreen.WORKOUT_FORM -> FormScaffold(snackbarHostState, "Workout", onBack = { viewModel.navigate(AppScreen.PLANS) }) {
            WorkoutFormScreen(state, viewModel)
        }
        AppScreen.ACTIVE_SESSION -> FormScaffold(snackbarHostState, "Active workout", onBack = { viewModel.navigate(AppScreen.TODAY) }) {
            sessionState.SaveableStateProvider("active") { ActiveSessionScreen(state, viewModel) }
        }
    }
}

@Composable
private fun MainScaffold(
    viewModel: WorkoutViewModel,
    selected: AppScreen,
    snackbarHostState: SnackbarHostState,
    content: @Composable () -> Unit,
) {
    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selected == AppScreen.TODAY,
                    onClick = { viewModel.navigate(AppScreen.TODAY) },
                    icon = { Icon(Icons.Default.Today, contentDescription = "Today") },
                    label = { Text("Today") },
                )
                NavigationBarItem(
                    selected = selected == AppScreen.PLANS,
                    onClick = { viewModel.navigate(AppScreen.PLANS) },
                    icon = { Icon(Icons.Default.FitnessCenter, contentDescription = "Plans") },
                    label = { Text("Plans") },
                )
                NavigationBarItem(
                    selected = selected == AppScreen.HISTORY,
                    onClick = { viewModel.navigate(AppScreen.HISTORY) },
                    icon = { Icon(Icons.Default.History, contentDescription = "History") },
                    label = { Text("History") },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        content = { padding -> Box(Modifier.padding(padding).fillMaxSize()) { content() } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FormScaffold(
    snackbarHostState: SnackbarHostState,
    title: String,
    onBack: () -> Unit,
    backLabel: String = "Back",
    content: @Composable () -> Unit,
) {
    Scaffold(
        topBar = {
            androidx.compose.material3.TopAppBar(
                title = { Text(title) },
                navigationIcon = { TextButton(onClick = onBack) { Text(backLabel) } },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        content = { padding -> Box(Modifier.padding(padding).fillMaxSize()) { content() } },
    )
}

@Composable
private fun TodayScreen(state: WorkoutUiState, viewModel: WorkoutViewModel) {
    val today = LocalDate.now()
    var workoutToStart by remember { mutableStateOf<Workout?>(null) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text("Today", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text(today.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        state.activeSession?.let { session ->
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Workout in progress", fontWeight = FontWeight.Bold)
                        Text(session.workoutName)
                        Button(onClick = { viewModel.navigate(AppScreen.ACTIVE_SESSION) }) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Resume workout")
                        }
                    }
                }
            }
        }
        item { Text("Scheduled workouts", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold) }
        if (state.todayWorkouts.isEmpty()) {
            item { EmptyState("No workouts scheduled for today.", "Create one from Plans.") }
        } else {
            items(state.todayWorkouts, key = { it.id }) { workout ->
                WorkoutCard(
                    workout = workout,
                    exerciseNames = state.exercises.associate { it.id to it.name },
                    enabled = state.activeSession == null,
                    onStart = { workoutToStart = workout },
                )
            }
        }
    }
    workoutToStart?.let { workout ->
        WorkoutStartDialog(
            workout = workout,
            exercises = state.exercises,
            onDismiss = { workoutToStart = null },
            onStart = { substitutions, additions ->
                if (viewModel.startSession(workout.id, substitutions, additions)) workoutToStart = null
            },
        )
    }
}

@Composable
private fun WorkoutStartDialog(
    workout: Workout,
    exercises: List<Exercise>,
    onDismiss: () -> Unit,
    onStart: (Map<String, String>, List<String>) -> Unit,
) {
    val exerciseById = exercises.associateBy { it.id }
    var substitutions by remember(workout.id) { mutableStateOf(emptyMap<String, String>()) }
    var additionalIds by remember(workout.id) { mutableStateOf(emptyList<String>()) }
    var choosingFor by remember(workout.id) { mutableStateOf<String?>(null) }
    var choosingAdditional by remember(workout.id) { mutableStateOf(false) }

    if (choosingFor != null || choosingAdditional) {
        val plannedId = choosingFor
        val usedIds = workout.exercises.flatMap { listOf(it.exerciseId, substitutions[it.exerciseId] ?: it.exerciseId) }.toSet() + additionalIds
        val selectedId = plannedId?.let { substitutions[it] ?: it }
        val options = exercises.filter { !it.archived && (it.id == selectedId || it.id !in usedIds) }
        AlertDialog(
            onDismissRequest = { choosingFor = null; choosingAdditional = false },
            title = { Text(if (choosingAdditional) "Add exercise" else "Choose substitute") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (choosingAdditional) "This exercise applies to this workout only." else "This replacement applies to this workout only.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    options.forEach { exercise ->
                        TextButton(
                            onClick = {
                                if (plannedId != null) substitutions = substitutions + (plannedId to exercise.id)
                                else additionalIds = additionalIds + exercise.id
                                choosingFor = null
                                choosingAdditional = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(exercise.name, fontWeight = FontWeight.SemiBold)
                                Text(exercise.targetSummary(exerciseById), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosingFor = null; choosingAdditional = false }) { Text("Back") } },
        )
    } else AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Customize ${workout.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Substitutions and one-time additions", color = MaterialTheme.colorScheme.onSurfaceVariant)
                workout.exercises.sortedBy { it.position }.forEach { ref ->
                    val planned = exerciseById[ref.exerciseId]
                    val performed = exerciseById[substitutions[ref.exerciseId] ?: ref.exerciseId]
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(planned?.name ?: "Unavailable exercise", fontWeight = FontWeight.SemiBold)
                            performed?.let { Text(it.targetSummary(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            if (performed != null && performed.id != planned?.id) {
                                Text("Will perform: ${performed.name}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        TextButton(onClick = { choosingFor = ref.exerciseId }) { Text("Substitute") }
                    }
                }
                if (additionalIds.isNotEmpty()) {
                    Text("Added for this session", fontWeight = FontWeight.SemiBold)
                    additionalIds.forEach { id ->
                        exerciseById[id]?.let { exercise ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(exercise.name, fontWeight = FontWeight.SemiBold)
                                    Text(exercise.targetSummary(exerciseById), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(onClick = { additionalIds = additionalIds - id }) { Text("Remove") }
                            }
                        }
                    }
                }
                OutlinedButton(onClick = { choosingAdditional = true }, modifier = Modifier.fillMaxWidth()) { Text("Add exercise") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        confirmButton = { Button(onClick = { onStart(substitutions, additionalIds) }) { Text("Start workout") } },
    )
}

@Composable
private fun PlansScreen(
    state: WorkoutUiState,
    viewModel: WorkoutViewModel,
    onImport: () -> Unit,
    onExport: () -> Unit,
) {
    var workoutToStart by remember { mutableStateOf<Workout?>(null) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("Plans", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                    Text("Build reusable workouts", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row {
                    IconButton(onClick = { viewModel.navigate(AppScreen.EXERCISE_FORM) }) { Icon(Icons.Default.Add, "New exercise") }
                    IconButton(onClick = { viewModel.navigate(AppScreen.WORKOUT_FORM) }) { Icon(Icons.Default.CalendarMonth, "New workout") }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onImport,
                    enabled = state.activeSession == null && !viewModel.programTransferRunning,
                    modifier = Modifier.weight(1f),
                ) { Text("Import program") }
                OutlinedButton(
                    onClick = onExport,
                    enabled = !viewModel.programTransferRunning,
                    modifier = Modifier.weight(1f),
                ) { Text("Export program") }
            }
        }
        item { Text("Workouts", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold) }
        if (state.workouts.isEmpty()) {
            item { EmptyState("No workouts yet.", "Use the calendar button to create one.") }
        } else {
            items(state.workouts, key = { it.id }) { workout ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(workout.name, fontWeight = FontWeight.Bold)
                                Text("${workout.exercises.size} exercises  ·  ${workout.scheduledDays.displayDays()}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { viewModel.navigate(AppScreen.WORKOUT_FORM, workoutId = workout.id) }) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit workout", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        Button(
                            onClick = { workoutToStart = workout },
                            enabled = state.activeSession == null,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Start once")
                        }
                    }
                }
            }
        }
        item { Text("Exercises", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold) }
        if (state.exercises.isEmpty()) {
            item { EmptyState("No exercises yet.", "Use the plus button to create one.") }
        } else {
            items(state.exercises, key = { it.id }) { exercise ->
                Card(Modifier.fillMaxWidth().clickable { viewModel.navigate(AppScreen.EXERCISE_FORM, exerciseId = exercise.id) }) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(exercise.name, fontWeight = FontWeight.Bold)
                            Text(exercise.targetSummary(state.exercises.associateBy { it.id }), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.Default.Edit, contentDescription = "Edit exercise", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
    workoutToStart?.let { workout ->
        WorkoutStartDialog(
            workout = workout,
            exercises = state.exercises,
            onDismiss = { workoutToStart = null },
            onStart = { substitutions, additions ->
                if (viewModel.startSession(workout.id, substitutions, additions)) workoutToStart = null
            },
        )
    }
}

@Composable
private fun HistoryScreen(
    history: List<WorkoutSession>,
    listState: LazyListState,
    onOpenSession: (String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text("History", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        }
        if (history.isEmpty()) {
            item { EmptyState("No completed workouts yet.", "Your finished sessions will appear here.") }
        } else {
            items(history, key = { it.id }) { session ->
                HistoryCard(session) { onOpenSession(session.id) }
            }
        }
    }
}

@Composable
private fun HistoryCard(session: WorkoutSession, onOpen: () -> Unit) {
    val count = session.exercises.size
    val exerciseCount = if (count == 1) "1 exercise" else "$count exercises"
    Card(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    session.workoutName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text("${session.localDate}  ·  $exerciseCount", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
    }
}

@Composable
private fun HistoryDetailScreen(session: WorkoutSession) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(session.workoutName, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(session.localDate, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (session.note.isNotBlank()) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Workout note", style = MaterialTheme.typography.titleSmall)
                        Text(session.note, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        items(session.exercises, key = { it.id }) { entry ->
            val outcome = when (entry.upperRepTargetReached) {
                true -> "Completed at upper target"
                false -> "Completed within range"
                null -> entry.outcome?.name?.lowercase()?.replace('_', ' ')?.replaceFirstChar(Char::uppercaseChar) ?: "Unknown"
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(entry.performedExerciseName, style = MaterialTheme.typography.titleMedium)
                    Text(entry.targetSummary(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(outcome, style = MaterialTheme.typography.labelLarge)
                    if (entry.note.isNotBlank()) {
                        Text("Exercise note", style = MaterialTheme.typography.titleSmall)
                        Text(entry.note, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkoutCard(workout: Workout, exerciseNames: Map<String, String>, enabled: Boolean, onStart: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(workout.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("${workout.exercises.size} exercises  ·  ${workout.scheduledDays.displayDays()}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                workout.exercises.sortedBy { it.position }.joinToString("  •  ") { exerciseNames[it.exerciseId] ?: "Archived exercise" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onStart, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Start workout")
            }
        }
    }
}

@Composable
private fun ExerciseFormScreen(state: WorkoutUiState, viewModel: WorkoutViewModel) {
    val session = state.activeSession
    val entry = state.editingSessionExerciseId?.let { id ->
        session?.exercises?.firstOrNull { it.id == id } ?: return
    }
    val existing = entry?.performedExercise() ?: state.exercises.firstOrNull { it.id == state.editingExerciseId }
    val ladder = existing?.movementLadder
    val sessionProgression = entry?.performedProgression
    var editLadder by remember(existing?.id) { mutableStateOf(false) }
    var chooseEasier by remember(existing?.id) { mutableStateOf(false) }
    var name by remember(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var sets by remember(existing?.id) { mutableStateOf(existing?.setCount?.toString() ?: "3") }
    var reps by remember(existing?.id) { mutableStateOf(existing?.repCount?.toString() ?: "8") }
    var maxReps by remember(existing?.id) { mutableStateOf(existing?.maxRepCount?.toString().orEmpty()) }
    var isRange by remember(existing?.id) { mutableStateOf(existing?.maxRepCount != null) }
    var targetSide by remember(existing?.id) { mutableStateOf(existing?.targetSide ?: TargetSide.BILATERAL) }
    var seconds by remember(existing?.id) { mutableStateOf(existing?.durationSeconds?.toString() ?: "60") }
    var targetType by remember(existing?.id) { mutableStateOf(existing?.targetType ?: ExerciseTargetType.REPS) }
    var weight by remember(existing?.id) { mutableStateOf(existing?.currentWeightLb?.toString()?.removeSuffix(".0") ?: "0") }
    var increase by remember(existing?.id) { mutableStateOf(existing?.increaseLb?.toString()?.removeSuffix(".0") ?: "0") }
    var decrease by remember(existing?.id) { mutableStateOf(existing?.decreaseLb?.toString()?.removeSuffix(".0") ?: "0") }

    val progressionEditor = key(existing?.id) {
        rememberProgressionEditor(existing?.progression, existing?.increaseLb ?: 0.0, existing?.decreaseLb ?: 0.0)
    }

    FormColumn {
        if (entry != null) {
            Text(entry.performedExerciseName, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("This workout only. To change future targets, edit the exercise in Plans.")
        } else {
            Text(if (existing == null) "New exercise" else "Edit exercise", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("These settings apply to future workouts wherever this exercise is used.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        if (existing != null && entry == null) {
            if (ladder != null) {
                Text("Movement ladder", fontWeight = FontWeight.SemiBold)
                Text(existing.targetSummary(state.exercises.associateBy { it.id }))
            }
            OutlinedButton(onClick = { editLadder = true }, enabled = state.activeSession == null) {
                Text(if (ladder == null) "Set up a movement ladder" else "Edit ladder")
            }
            if (ladder != null && ladder.currentRung > 0) {
                TextButton(onClick = { chooseEasier = true }, enabled = state.activeSession == null) {
                    Text("Choose an easier rung")
                }
            }
        }
        if (ladder == null) {
            Text("Target", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            TargetTypePicker(targetType == ExerciseTargetType.TIME, isRange) { timed, range ->
                targetType = if (timed) ExerciseTargetType.TIME else ExerciseTargetType.REPS
                isRange = range
            }
            TargetSidePicker(targetSide) { targetSide = it }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumberField("Sets", sets, { sets = it }, Modifier.weight(1f))
                if (targetType == ExerciseTargetType.REPS) {
                    NumberField(if (isRange) "Minimum reps" else "Reps", reps, { reps = it }, Modifier.weight(1f))
                } else {
                    NumberField("Seconds per set", seconds, { seconds = it }, Modifier.weight(1f))
                }
            }
            if (isRange) {
                NumberField("Maximum reps", maxReps, { maxReps = it }, Modifier.fillMaxWidth())
            }
            if (entry?.performedMovementLevel == null) {
                NumberField(if (entry != null) "Weight this workout (lb)" else "Current weight (lb)", weight, { weight = it }, Modifier.fillMaxWidth())
                if (entry == null) {
                    ProgressionEditor(progressionEditor, targetType, isRange)
                } else if (sessionProgression == null) {
                    Text("Weight progression", style = MaterialTheme.typography.titleMedium)
                    Text("When you finish, your result applies these amounts once to the plan weight. Future workouts keep their progression settings.")
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NumberField("Increase by (lb)", increase, { increase = it }, Modifier.weight(1f))
                        NumberField("Decrease by (lb)", decrease, { decrease = it }, Modifier.weight(1f))
                    }
                } else {
                    Text(sessionProgression.description())
                    Text("Edit progression settings in Plans.")
                }
            }
        }
        Button(
            onClick = {
                val parsedSets = sets.toIntOrNull() ?: 0
                val parsedReps = reps.toIntOrNull()?.takeIf { it > 0 } ?: if (targetType == ExerciseTargetType.REPS) 0 else 1
                val parsedMax = if (isRange) maxReps.toIntOrNull() ?: 0 else null
                val parsedSeconds = seconds.toIntOrNull()?.takeIf { it > 0 }
                    ?: if (targetType == ExerciseTargetType.TIME) 0 else DEFAULT_DURATION_SECONDS
                val parsedWeight = weight.toDoubleOrNull() ?: -1.0
                val progression = when {
                    ladder != null -> checkNotNull(existing).let { ProgressionValues(it.progression, it.increaseLb, it.decreaseLb) }
                    entry != null -> ProgressionValues(
                        sessionProgression, increase.toDoubleOrNull() ?: -1.0, decrease.toDoubleOrNull() ?: -1.0,
                    )
                    else -> checkNotNull(progressionEditor.values())
                }
                if (existing == null) {
                    viewModel.createExercise(
                        name, parsedSets, parsedReps, parsedWeight, progression.increaseLb, progression.decreaseLb,
                        targetType, parsedSeconds, parsedMax, targetSide, progression.rule,
                    )
                } else {
                    val edited = existing.copy(
                        name = name, setCount = parsedSets, repCount = parsedReps, currentWeightLb = parsedWeight,
                        increaseLb = progression.increaseLb, decreaseLb = progression.decreaseLb, targetType = targetType,
                        durationSeconds = parsedSeconds, maxRepCount = parsedMax, targetSide = targetSide,
                        progression = progression.rule,
                    )
                    if (entry != null) viewModel.updateSessionExercise(checkNotNull(session).id, entry.id, edited)
                    else viewModel.updateExercise(edited)
                }
            },
            enabled = entry != null || ladder != null || progressionEditor.values() != null,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Default.Save, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text(if (entry != null) "Save for this workout" else "Save exercise")
        }
        if (entry == null && existing != null) {
            OutlinedButton(onClick = { if (viewModel.archiveExercise(existing.id)) viewModel.navigate(AppScreen.PLANS) }, modifier = Modifier.fillMaxWidth()) {
                Text("Archive exercise")
            }
        }
    }
    if (editLadder && existing != null) {
        MovementLadderEditor(existing, state.exercises, onDismiss = { editLadder = false }) {
            viewModel.setMovementLadder(existing.id, it)
        }
    }
    if (chooseEasier && existing != null && ladder != null) {
        EasierRungDialog(ladder.rungs, ladder.currentRung, state.exercises, forThisWorkout = false, onDismiss = { chooseEasier = false }) {
            viewModel.selectEasierMovement(existing.id, it)
        }
    }
}

@Composable
private fun WorkoutFormScreen(state: WorkoutUiState, viewModel: WorkoutViewModel) {
    val existing = state.workouts.firstOrNull { it.id == state.editingWorkoutId }
    var name by remember(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var selectedIds by remember(existing?.id) {
        mutableStateOf<List<String>>(existing?.exercises?.sortedBy { it.position }?.map { it.exerciseId } ?: emptyList())
    }
    var selectedDays by remember(existing?.id) { mutableStateOf(existing?.scheduledDays ?: emptySet()) }

    FormColumn {
        Text(if (existing == null) "New workout" else "Edit workout", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        OutlinedTextField(name, { name = it }, label = { Text("Workout name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Text("Repeat on", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            DayOfWeek.values().forEach { day ->
                FilterChip(selected = day in selectedDays, onClick = { selectedDays = selectedDays.toggle(day) }, label = { Text(day.shortLabel()) })
            }
        }
        Text("Exercise order", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (selectedIds.isEmpty()) {
            Text("No exercises selected yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            selectedIds.forEachIndexed { index, id ->
                val exercise = state.exercises.firstOrNull { it.id == id }
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Row(Modifier.padding(start = 13.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${index + 1}. ${exercise?.name ?: "Archived exercise"}", fontWeight = FontWeight.SemiBold)
                            exercise?.let { Text(it.targetSummary(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                        IconButton(onClick = { if (index > 0) selectedIds = selectedIds.swap(index, index - 1) }, enabled = index > 0) {
                            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Move up")
                        }
                        IconButton(onClick = { if (index < selectedIds.lastIndex) selectedIds = selectedIds.swap(index, index + 1) }, enabled = index < selectedIds.lastIndex) {
                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Move down")
                        }
                        IconButton(onClick = { selectedIds = selectedIds - id }) {
                            Icon(Icons.Default.Close, contentDescription = "Remove exercise")
                        }
                    }
                }
            }
        }
        Text("Add exercises", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (state.exercises.isEmpty()) {
            Text("Create exercises first from the Plans screen.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            state.exercises.filter { it.id !in selectedIds }.forEach { exercise ->
                Card(Modifier.fillMaxWidth().clickable { selectedIds = selectedIds + exercise.id }) {
                    Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text(exercise.name, fontWeight = FontWeight.SemiBold)
                            Text(exercise.targetSummary(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        Button(onClick = {
            val id: String?
            val saved = if (existing == null) {
                id = viewModel.createWorkout(name)
                id != null
            } else {
                id = existing.id
                viewModel.updateWorkout(existing.id, name)
            }
            if (saved && id != null) {
                val originalIds = existing?.exercises?.map { it.exerciseId }?.toSet().orEmpty()
                selectedIds.filterNot { it in originalIds }.forEach { viewModel.addExercise(id, it) }
                originalIds.filterNot { it in selectedIds }.forEach { viewModel.removeExercise(id, it) }
                viewModel.reorderExercises(id, selectedIds)
                viewModel.assignDays(id, selectedDays)
                viewModel.navigate(AppScreen.PLANS)
            }
        }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.Save, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Save workout")
        }
        existing?.let {
            OutlinedButton(onClick = { if (viewModel.archiveWorkout(it.id)) viewModel.navigate(AppScreen.PLANS) }, modifier = Modifier.fillMaxWidth()) { Text("Archive workout") }
        }
    }
}

@Composable
private fun ActiveSessionScreen(state: WorkoutUiState, viewModel: WorkoutViewModel) {
    val session = state.activeSession ?: return
    var sessionNote by rememberSaveable(session.id) { mutableStateOf(session.note) }
    var showCancelConfirmation by remember(session.id) { mutableStateOf(false) }
    var showAddExercise by remember(session.id) { mutableStateOf(false) }
    var exerciseToRemove by remember(session.id) { mutableStateOf<SessionExercise?>(null) }
    var chooseEasierFor by remember(session.id) { mutableStateOf<SessionExercise?>(null) }
    var movementAdvancements by rememberSaveable(session.id) { mutableStateOf(arrayListOf<String>()) }

    FormColumn {
        Text(session.workoutName, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("${session.exercises.count { it.outcome != null }} of ${session.exercises.size} exercises marked", color = MaterialTheme.colorScheme.onSurfaceVariant)
        session.exercises.sortedBy { it.position }.forEach { entry ->
            SessionExerciseCard(
                entry = entry,
                onEdit = { viewModel.navigate(AppScreen.EXERCISE_FORM, sessionExerciseId = entry.id) },
                onMark = { outcome, note, upperReached ->
                    if (viewModel.markExercise(session.id, entry.plannedExerciseId, outcome, note, upperReached)) {
                        movementAdvancements = ArrayList(movementAdvancements - entry.id)
                    }
                },
                onKeepNextTargetUnchanged = { keepUnchanged ->
                    viewModel.setKeepNextTargetUnchanged(session.id, entry.id, keepUnchanged)
                },
                advanceMovement = entry.id in movementAdvancements,
                onAdvanceMovement = { advance ->
                    movementAdvancements = ArrayList(if (advance) movementAdvancements + entry.id else movementAdvancements - entry.id)
                },
                onChooseEasier = { chooseEasierFor = entry },
                onRemove = { exerciseToRemove = entry },
            )
        }
        OutlinedButton(onClick = { showAddExercise = true }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.Add, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Add exercise")
        }
        OutlinedTextField(sessionNote, { sessionNote = it }, label = { Text("Workout notes") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
        Button(onClick = {
            val advance = session.exercises.filter {
                it.id in movementAdvancements && !it.keepNextTargetUnchanged && it.canAdvanceMovement()
            }.map { it.id }.toSet()
            viewModel.finishSession(session.id, sessionNote, advance)
        }, modifier = Modifier.fillMaxWidth()) {
            Text("Finish workout")
        }
        OutlinedButton(onClick = { showCancelConfirmation = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Cancel workout")
        }
    }

    chooseEasierFor?.let { entry ->
        val level = entry.performedMovementLevel
        val ladder = state.exercises.firstOrNull { it.id == level?.ladderExerciseId }?.movementLadder
        if (level != null && ladder != null) {
            EasierRungDialog(ladder.rungs, level.rung, state.exercises, forThisWorkout = true, onDismiss = { chooseEasierFor = null }) {
                viewModel.selectEasierSessionMovement(session.id, entry.id, it)
            }
        }
    }

    if (showCancelConfirmation) {
        AlertDialog(
            onDismissRequest = { showCancelConfirmation = false },
            title = { Text("Cancel workout?") },
            text = { Text("Your exercise results and workout note will be discarded. No weights will change.") },
            dismissButton = { TextButton(onClick = { showCancelConfirmation = false }) { Text("Keep working") } },
            confirmButton = {
                TextButton(onClick = {
                    if (viewModel.cancelSession(session.id)) showCancelConfirmation = false
                }) { Text("Cancel workout") }
            },
        )
    }

    if (showAddExercise) {
        SessionExercisePickerDialog(
            session = session,
            exercises = state.exercises,
            onDismiss = { showAddExercise = false },
            onAdd = { exerciseId -> viewModel.addSessionExercise(session.id, exerciseId) },
        )
    }

    exerciseToRemove?.let { entry ->
        AlertDialog(
            onDismissRequest = { exerciseToRemove = null },
            title = { Text("Remove exercise?") },
            text = { Text("${entry.performedExerciseName} will be removed from this workout only.") },
            dismissButton = { TextButton(onClick = { exerciseToRemove = null }) { Text("Keep it") } },
            confirmButton = {
                TextButton(onClick = {
                    if (viewModel.removeSessionExercise(session.id, entry.id)) exerciseToRemove = null
                }) { Text("Remove") }
            },
        )
    }
}

@Composable
private fun SessionExercisePickerDialog(
    session: WorkoutSession,
    exercises: List<Exercise>,
    onDismiss: () -> Unit,
    onAdd: (String) -> Boolean,
) {
    val usedIds = session.exercises.flatMap { listOf(it.plannedExerciseId, it.performedExerciseId) }.toSet()
    val options = exercises.filter { !it.archived && it.id !in usedIds }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add exercise") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("This exercise applies to this workout only.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (options.isEmpty()) {
                    Text("No other exercises are available.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    options.forEach { exercise ->
                        TextButton(
                            onClick = { if (onAdd(exercise.id)) onDismiss() },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(exercise.name, fontWeight = FontWeight.SemiBold)
                                Text(exercise.targetSummary(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun SessionExerciseCard(
    entry: SessionExercise,
    onEdit: () -> Unit,
    onMark: (ExerciseOutcome, String, Boolean?) -> Unit,
    onKeepNextTargetUnchanged: (Boolean) -> Unit,
    advanceMovement: Boolean,
    onAdvanceMovement: (Boolean) -> Unit,
    onChooseEasier: () -> Unit,
    onRemove: () -> Unit,
) {
    var note by rememberSaveable(entry.id) { mutableStateOf(entry.note) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(entry.performedExerciseName, fontWeight = FontWeight.Bold)
                    if (entry.performedExerciseId != entry.plannedExerciseId) {
                        val planned = targetDescription(
                            entry.plannedTargetType, entry.plannedRepCount, entry.plannedMaxRepCount,
                            entry.plannedDurationSeconds, entry.plannedTargetSide,
                        )
                        Text(
                            "Planned: ${entry.plannedExerciseName} · ${entry.plannedSetCount} sets × $planned",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (entry.isAdHoc) {
                        Text("Added for this session", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Text(entry.targetSummary(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (entry.outcome == null) {
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit exercise for this workout")
                    }
                }
            }
            val level = entry.performedMovementLevel
            if (level != null) {
                Text(level.advancementCriteria(), style = MaterialTheme.typography.bodySmall)
                if (entry.outcome == null && level.rung > 0) {
                    TextButton(onClick = onChooseEasier) { Text("Choose an easier rung") }
                }
            }
            entry.performedProgression?.let { rule ->
                Text(rule.description(), style = MaterialTheme.typography.bodySmall)
            }
            val bothSides = entry.performedTargetSide == TargetSide.PER_SIDE
            val maxReps = entry.performedMaxRepCount
            val completed = entry.outcome == ExerciseOutcome.COMPLETED
            if (maxReps != null) {
                val side = if (bothSides) " on each side" else ""
                Text(
                    "Complete at least ${entry.performedRepCount} reps in every set$side." +
                        if (level == null) " Reach $maxReps in every set$side to progress." else "",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutcomeButton("Within range", completed && entry.upperRepTargetReached == false, MaterialTheme.colorScheme.primaryContainer) {
                        onMark(ExerciseOutcome.COMPLETED, note, false)
                    }
                    OutcomeButton("Upper target reached", completed && entry.upperRepTargetReached == true, MaterialTheme.colorScheme.primaryContainer) {
                        onMark(ExerciseOutcome.COMPLETED, note, true)
                    }
                }
            } else if (bothSides) {
                Text("Complete the target on both sides in every set.", style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (maxReps == null) {
                    OutcomeButton("Completed", completed, MaterialTheme.colorScheme.primaryContainer) {
                        onMark(ExerciseOutcome.COMPLETED, note, null)
                    }
                }
                OutcomeButton("Too hard", entry.outcome == ExerciseOutcome.TOO_HARD, Color(0xFFFFF1D8)) {
                    onMark(ExerciseOutcome.TOO_HARD, note, null)
                }
                OutcomeButton("Not completed", entry.outcome == ExerciseOutcome.NOT_COMPLETED, MaterialTheme.colorScheme.surfaceVariant) {
                    onMark(ExerciseOutcome.NOT_COMPLETED, note, null)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                    value = entry.keepNextTargetUnchanged,
                    role = Role.Checkbox,
                    onValueChange = onKeepNextTargetUnchanged,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = entry.keepNextTargetUnchanged, onCheckedChange = null)
                Spacer(Modifier.width(8.dp))
                Text("Keep next target unchanged")
            }
            if (!entry.keepNextTargetUnchanged && entry.canAdvanceMovement()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = advanceMovement, onCheckedChange = onAdvanceMovement)
                    Text("Advance to the next rung when I finish", Modifier.clickable { onAdvanceMovement(!advanceMovement) })
                }
            }
            OutlinedTextField(note, { note = it }, label = { Text("Exercise notes") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            if (entry.isAdHoc) {
                TextButton(onClick = onRemove) { Text("Remove from session") }
            }
        }
    }
}

@Composable
private fun RowScope.OutcomeButton(label: String, selected: Boolean, selectedColor: Color, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp), colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(containerColor = if (selected) selectedColor else Color.Transparent)) {
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun FormColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        content = content,
    )
}

@Composable
internal fun TargetTypePicker(isTimed: Boolean, isRange: Boolean, onPick: (Boolean, Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(!isTimed && !isRange, { onPick(false, false) }, label = { Text("Reps") })
        FilterChip(isRange, { onPick(false, true) }, label = { Text("Rep range") })
        FilterChip(isTimed, { onPick(true, false) }, label = { Text("Time") })
    }
}

@Composable
internal fun TargetSidePicker(side: TargetSide, onPick: (TargetSide) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(side == TargetSide.BILATERAL, { onPick(TargetSide.BILATERAL) }, label = { Text("Bilateral") })
        FilterChip(side == TargetSide.PER_SIDE, { onPick(TargetSide.PER_SIDE) }, label = { Text("Per side") })
    }
}

@Composable
internal fun NumberField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier,
    decimal: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
        modifier = modifier,
    )
}

@Composable
private fun EmptyState(title: String, detail: String) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun Set<DayOfWeek>.displayDays(): String = if (isEmpty()) "No days assigned" else sortedBy(DayOfWeek::getValue).joinToString(", ") { it.shortLabel() }

private fun DayOfWeek.shortLabel(): String = name.take(3).lowercase().replaceFirstChar(Char::uppercaseChar)

private fun <T> Set<T>.toggle(value: T): Set<T> = if (value in this) this - value else this + value

private fun <T> List<T>.swap(first: Int, second: Int): List<T> = toMutableList().also {
    val value = it[first]
    it[first] = it[second]
    it[second] = value
}

private fun Double.prettyLb(): String = if (this % 1.0 == 0.0) toInt().toString() else "%.2f".format(this).trimEnd('0').trimEnd('.')

private fun Exercise.targetSummary(exercises: Map<String, Exercise> = emptyMap()): String {
    movementLadder?.let { ladder ->
        val movement = exercises[ladder.current.exerciseId]?.name?.let { "$it · " }.orEmpty()
        return "${movement}Rung ${ladder.currentRung + 1} of ${ladder.rungs.size} · ${ladder.current.sets} sets × ${ladder.current.target.description()}"
    }
    val target = targetDescription(targetType, repCount, maxRepCount, durationSeconds, targetSide)
    return "$setCount sets × $target  ·  ${currentWeightLb.prettyLb()} lb"
}

private fun SessionExercise.targetSummary(): String {
    val target = targetDescription(
        performedTargetType, performedRepCount, performedMaxRepCount, performedDurationSeconds, performedTargetSide,
    )
    val difficulty = performedMovementLevel?.label() ?: "${performedWeightLb.prettyLb()} lb"
    return "$performedSetCount sets × $target  ·  $difficulty"
}
