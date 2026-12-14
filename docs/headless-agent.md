# Headless agent client

WorkoutApp exposes the same application core used by the Android UI through a line-oriented JSON client. Each input line produces one JSON response line on stdout, so an agent can drive the app without a device, emulator, screenshots, or accessibility tooling.

## Build and run

From the repository root:

```powershell
./gradlew.bat :workout-agent:installDist --no-daemon
Get-Content .\commands.jsonl | .\workout-agent\build\install\workout-agent\bin\workout-agent.bat --jsonl --db .\agent-data\workout.db
```

On macOS or Linux, use the generated `bin/workout-agent` launcher instead of the `.bat` launcher.

The database path is explicit and isolated from the Android app. The agent can keep a long-running process open and send commands incrementally, or start a new process against the same database to verify restart and recovery behavior.

## Command shape

The supported operations are:

```text
create_exercise, update_exercise, archive_exercise, list_exercises
create_workout, update_workout, archive_workout, list_workouts
add_exercise, remove_exercise, reorder_exercises, schedule_workout
today, start_session, add_session_exercise, remove_session_exercise, get_session, mark_exercise, set_session_note
finish_session, cancel_session, history, state
export_program, preview_program, import_program
```

`start_session` accepts an optional `substitutions` object whose keys are planned exercise IDs and whose values are performed exercise IDs. These substitutions are validated and snapshotted when the session starts; they never modify the workout template.
It also accepts optional `additionalExerciseIds`, which append existing exercises to that session only. While active, `add_session_exercise` and `remove_session_exercise` provide the same temporary behavior. Planned entries cannot be removed, and an effective exercise can appear only once in a session.

Exercise create and update commands accept `targetType` (`REPS` by default or `TIME`) and `targetSide` (`BILATERAL` by default or `PER_SIDE`). For a fixed rep target send `reps`. For a range send `reps` as the minimum and `maxReps` as the upper bound. For a timed hold send `seconds` or `durationSeconds` (default 60). With `PER_SIDE`, the target applies to both sides in every set and the set count stays the same. Holds are self-reported through the existing exercise outcomes.

For a rep range, report `COMPLETED` when every set reached at least the minimum on all required sides. Include `"upperRepTargetReached":true` if every set also reached the upper bound on all required sides, or `false` if at least one set or side stopped short of the upper bound. Finishing with `true` applies the configured weight increase once. Finishing with `false` keeps the weight, `TOO_HARD` applies the configured decrease, and `NOT_COMPLETED` keeps the weight. For fixed reps and timed holds, `COMPLETED` still applies the configured increase once. Omit `upperRepTargetReached` for other outcomes and fixed or timed targets.

Session responses include planned and performed target sides, any respective maximum rep count, and the upper-target result when recorded. The session retains these values when exercise definitions are edited.

Example sequence:

```jsonl
{"op":"create_exercise","name":"Bench Press","sets":3,"reps":5,"weightLb":100,"increaseLb":5,"decreaseLb":10}
{"op":"create_workout","name":"Push Day"}
{"op":"state"}
```

The first two responses contain generated IDs. Agents should read those IDs and use them in later commands rather than assuming stable identifiers.

Successful responses have this shape:

```json
{"ok":true,"op":"state","result":{...}}
```

Validation and domain failures are structured too:

```json
{"ok":false,"code":"incomplete_session","error":"Every exercise must have an outcome before finishing"}
```

## Movement ladders

- `set_movement_ladder` takes the owning exercise `id` and a `rungs` array ordered from easiest to hardest. Each rung has an `exerciseId`, `sets`, and a portable program `target`. Send an empty array to use weight progression again.
- `select_easier_movement` takes the owner `id` and an earlier zero-based `rung` for future sessions. `select_easier_session_movement` takes `sessionId`, `sessionExerciseId`, and an earlier `rung` for that workout. Choose the session rung before recording an outcome.
- Session entries expose `performedMovementLevel`, `movementAdvancementCriteria`, and `canAdvanceMovement`. When all sets hit the target (the upper target for a range) on all required sides, confirm advancement by including the session entry ID in `finish_session.advanceMovementEntryIds`. The finish call advances one rung and keeps the performed movement in history. The final rung, partial or too-hard outcomes, one-time easier rungs, and modified targets are ineligible.

## Program import and export

`export_program` returns a portable v1 program in `result`. To import a saved file, put its JSON object in the `program` field of a `preview_program` or `import_program` command and send the command on one line. See the [format and generic sample](program-format.md).

`preview_program` reports the counts, matches, field differences, blocking problems, and schedule overlaps without writing anything. Edit the `program` object and preview again to revise names, settings, membership, order, or schedule. Omit a workout to skip it. To resolve an exercise explicitly, pass an `exerciseActions` object keyed by incoming exercise key. Use `{"type":"reuse","exerciseId":"<local ID>"}` to keep an active local exercise and its settings, or `{"type":"skip"}` to omit the incoming exercise. Local IDs in this command are available from `list_exercises` or the preview’s `nameMatch` and stay outside the portable file.

Send the edited program and actions to `import_program` to confirm. The import revalidates against the current database and saves atomically. If the preview reports weekday overlaps you want to keep, include `"allowScheduleOverlap":true`. Leaving that field unset blocks imports with overlaps.

```jsonl
{"op":"export_program"}
{"op":"preview_program","program":{"version":1,"exercises":[],"workouts":[]}}
```

## Useful agent workflow

1. Create or inspect exercises.
2. Create a workout and add exercises in the intended order.
3. Assign one or more weekday numbers (`1` through `7`) or names (`MONDAY` through `SUNDAY`).
4. Start a session with an explicit date and optional pre-start substitutions.
5. Optionally add or remove session-only entries with `add_session_exercise` and `remove_session_exercise`.
6. Mark every exercise as `COMPLETED`, `TOO_HARD`, or `NOT_COMPLETED`, with optional notes.
7. Finish the session, optionally providing the final workout note in the finish_session command.
8. Or cancel the session; cancellation applies no progression and is omitted from completed history.
9. Inspect state, history, or get_session to verify snapshots, target values, temporary entries, and progression.

The shared core rejects plan edits while any session is active, requires an outcome for every exercise, clamps weight at zero, and makes repeated `finish_session` calls safe.

## Repeatable smoke check

After packaging the distribution, the repository includes a Windows smoke script:

```powershell
./scripts/headless-smoke.ps1
```

It launches the actual generated process, drives commands through stdin, verifies structured responses and progression, and cleans up its temporary database.
