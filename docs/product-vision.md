# WorkoutApp Product Vision

## Purpose

WorkoutApp is a simple, flexible, local-only Android app for planning workouts, logging sessions, and managing straightforward progressive overload.

The app should make it easy to define reusable exercises, compose them into workouts, assign workouts to recurring days, and preserve an accurate history of what was performed.

## MVP scope

### Exercises

Users create and manage their own exercises. The app does not need a built-in exercise catalog.

Each exercise contains:

- Name
- Set count
- Target mode: reps or time
- Rep count, when using rep mode
- Target duration in seconds per set, when using time mode
- Current weight
- One progression dimension with a step and optional cap
- Optional weight decrease for a too-hard workout

Exercise settings in Plans are shared wherever the same exercise is reused. If an exercise appears in multiple workouts, changing its settings or current weight affects all of those workouts. Switching target modes preserves the previous value for each mode.

The initial version only needs to support weight-based exercises using pounds; a target may be reps or time.

### Workouts

A workout is a named, ordered group of exercises.

Users can:

- Create, edit, and archive workouts.
- Add existing exercises to workouts.
- Remove exercises from workouts.
- Reorder exercises within a workout.
- Assign a workout to one or more days of the week.

The same workout can be scheduled on multiple days.

Users can also start any workout one time from the Plans screen without changing its weekday schedule.

### Workout sessions

Starting a scheduled workout creates a workout session for that date. The session records the exercise results and notes without changing the historical record of earlier sessions.

For each exercise in a session, the user can:

- Mark it completed.
- Mark it not completed.
- Mark it too hard.
- Record notes for that exercise session.

The user can add an existing exercise to the current session before starting or while it is active. Added exercises are appended, use a snapshot of their settings at the time they are added, and can be removed from that session without changing the saved workout.

The user can also record notes for the workout session as a whole.

The app should track which workouts were completed on each calendar day and provide a history of past sessions.

An active workout can be cancelled. Cancellation does not apply progression and does not appear as a completed workout in history.

In **Active workout**, edit an unfinished exercise to change its weight, sets, fixed reps, rep range, hold duration, side target, or legacy weight progression amounts for this session. The entry keeps those values on resume and in history. Recording an outcome locks its targets. Use **Plans** to edit the shared exercise for future sessions. Those edits leave active and past entries unchanged.

## Progressive overload rules

Choose the progression dimension in the exercise editor under **Plans**. New exercises start with uncapped weight progression and both weight amounts set to zero. Weight and sets work with rep and time targets. Reps progression requires a fixed or ranged rep target. Hold progression requires a time target. To use a movement ladder, save the exercise and open **Set up a movement ladder**. Selecting a ladder replaces configured numeric progression. A ladder advances through the existing confirmation flow and stops at the final rung.

A qualifying completion applies the chosen step once to the current plan target. For fixed reps or holds, complete every set on all required sides. For a range, reach the upper bound in every set on all required sides. Rep progression moves both bounds together and applies the cap to the upper bound. For example, a per-side range of 6–8 with a step of 3 and a cap of 9 becomes 7–9 reps per side. Per-side holds increase the seconds per side. Set progression changes the number of sets, with the side and per-set target preserved.

The last step can be smaller to reach the cap exactly. Further qualifying completions at the cap keep the target there. **Too hard** applies the saved weight decrease only in weight mode, with a floor of zero. **Not completed** keeps the target. **Keep next target unchanged** applies to the current workout and suppresses progression for that entry.

Session edits are recorded in history. Progression applies to the current saved target of the performed exercise, including a substitute, and uses the logged outcome and rep-range result. Rep and hold progression require the corresponding target mode in the logged entry. If the plan changes progression rules during an active workout, that entry skips numeric progression. Legacy weight settings retain the existing workout-only increase and decrease controls.

Workout notes are saved when the session is finished. Cancelling a workout discards its unsaved workout note.

## Temporary substitutions

Before starting a workout, a user can substitute an exercise with another existing exercise.

Substitution behavior:

- The substitution applies only to the current workout session.
- The underlying workout template is not changed.
- The session history records the planned exercise and the exercise actually performed.
- The performed substitute receives the session result and any applicable weight adjustment.
- The original planned exercise is not adjusted because it was not performed.

The same start-workout customization flow supports adding an existing exercise for this session only. An exercise may appear only once in a session, including across substitutions and additions. Temporary additions are marked in history.

## History and data integrity

Past workout sessions should remain accurate even when exercises or workout templates are later edited or archived.

Session history should preserve the relevant values from the time of the session, including:

- Date
- Workout name
- Planned exercise
- Performed exercise, if different
- Sets and reps used
- Target mode and duration used, when time-based
- Weight used
- Result status
- Exercise notes
- Workout notes

Editing a reusable exercise or workout changes future use, not past sessions.

## Product principles

- Keep the core workflow fast and uncomplicated.
- Prefer user-created content over a prebuilt fitness taxonomy.
- Preserve history rather than rewriting it when plans change.
- Make progressive overload predictable and easy to override through exercise settings.
- Keep all data local to the app for the initial version.

## Explicit non-goals for the initial version

The first version does not need:

- Built-in exercises
- Muscle groups
- Equipment metadata
- Exercise instructions or aliases
- Units other than pounds
- Data export or cloud sync
- Warm-up sets
- RPE or RIR tracking
- Timers or actual duration tracking
- Percentage-based programming or one-rep-max calculations
- Wearable integrations
- Social features

## Suggested primary screens

1. Today: scheduled workouts and recent completion history.
2. Workout editor: create workouts, add/reorder exercises, and assign weekdays.
3. Exercise editor: manage exercise settings and current weight.
4. Active workout: complete exercises and add notes.
5. History: browse completed workouts by date and inspect session details.
