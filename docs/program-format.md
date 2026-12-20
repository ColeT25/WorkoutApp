# Workout program JSON v1

A program is a UTF-8 JSON document with `version` set to the integer `1`, an `exercises` array, and a `workouts` array. Each array can be empty. Fields are required unless marked optional. The importer rejects unrecognized fields and versions. See the [generic sample program](examples/workout-program-v1.json).

## Exercise definitions

| Field | Value |
| --- | --- |
| `key` | Unique nonblank string within the file. Keys are case-sensitive and independent of database IDs. |
| `name` | Nonblank display name. Leading and trailing whitespace is removed on import. |
| `sets` | Positive integer. |
| `target` | Object specifying the target for each set. See the supported shapes below. |
| `startingWeightLb` | Finite nonnegative number in pounds. |
| `increaseLb`, `decreaseLb` | Finite nonnegative legacy weight progression amounts in pounds. With a `progression` object use zero for `increaseLb`. Only weight progression can use a nonzero `decreaseLb`. |
| `progression` | Optional numeric progression with `type`, `step`, and optional `cap`. Omit both progression objects for legacy weight behavior. |
| `movementLadder` | Optional movement progression. Use independently of `progression`. |

The `target.type` field selects one of these shapes.

| Target | Example |
| --- | --- |
| Fixed reps | `{"type":"reps","reps":8}` |
| Rep range | `{"type":"rep_range","minReps":8,"maxReps":12,"side":"PER_SIDE"}` |
| Timed hold | `{"type":"time","seconds":30,"side":"PER_SIDE"}` |

Rep counts and seconds must be positive integers. A range requires both bounds, with `maxReps` greater than `minReps`. Every shape accepts optional `side` with the value `"BILATERAL"` or `"PER_SIDE"`. Omitting `side` uses the original bilateral behavior. A per-side target applies to each side within the same set. For example, three sets of 8–12 reps per side are recorded as three sets, each with 8–12 reps on each side.

Existing v1 files with fixed reps or times can still be imported. App versions that predate this extension can read exports that use the original fixed bilateral target shapes. When switching modes after import, the other mode starts at one rep or 60 seconds.

### Numeric progression

Numeric progression uses one of these objects. Steps are positive. Caps are optional and must be at least the current target (the upper bound for a rep range). Weight uses finite pounds, and reps, hold seconds, and sets use whole numbers.

```jsonl
{"type": "weight", "step": 2.5, "cap": 35}
{"type": "reps", "step": 1, "cap": 12}
{"type": "hold_duration", "step": 5, "cap": 40}
{"type": "sets", "step": 1}
```

Version 1 exports retain the existing format when no numeric progression object is needed. Legacy files continue to import with their saved weight amounts and ladders. A file with the new field requires a release that supports configurable progression.

### Movement ladders

`movementLadder.rungs` is an array of at least two distinct movements ordered from easiest to hardest. Each rung contains an `exerciseKey` from the same program, positive `sets`, and a `target` using any of the shapes above. Linked definitions can be used on their own or shared by ladders. A ladder cannot link to itself or to another ladder. `currentRung` is a zero-based index and defaults to zero. Exports carry the current rung.

```json
"movementLadder": {
  "rungs": [
    {"exerciseKey":"incline", "sets":2, "target":{"type":"rep_range","minReps":6,"maxReps":10}},
    {"exerciseKey":"floor-hold", "sets":3, "target":{"type":"time","seconds":20}}
  ],
  "currentRung": 0
}
```

Numeric progression uses the exercise's base targets and weight settings. A session using a ladder takes its movement and target from the current rung. Import resolves every rung through the exercise mappings and blocks skipped, missing, incompatible, or duplicate links. Reusing a ladder requires its ordered mapped movements, targets, and current rung to agree with the incoming definition. Rename the incoming exercise to import a separate ladder.

## Workouts

| Field | Value |
| --- | --- |
| `name` | Nonblank display name. Leading and trailing whitespace is removed on import. |
| `exerciseKeys` | Array of exercise keys in execution order. Every key must resolve, and each effective exercise can appear only once in a workout. A shared exercise can appear in multiple workouts. |
| `days` | Array of weekday names from `"MONDAY"` through `"SUNDAY"`. Each name may appear once per workout. An empty array leaves the workout unscheduled. |

## Import and export on Android

1. Open **Plans → Import program** and choose a JSON file in Android’s document picker.
2. Review the draft and resolve any flagged problems. **Edit** changes an incoming exercise’s name, target, weight, or progression, or a workout’s name, membership, order, or weekdays. **Map** shows the differences from a selected local exercise before you choose to reuse it.
3. **Skip** leaves an item out of the import. If a workout references a skipped exercise, remove the reference, restore the exercise, or skip that workout. Duplicate workout names require renaming or skipping. Name checks are case-insensitive and include archived items.
4. Confirm with **Import program**. If multiple workouts would share a weekday, the preview lists the affected workouts and offers **Import with overlaps** to keep all assignments. **Cancel** discards the draft. Confirming revalidates the draft in a single transaction before saving.

An exact match reuses the active local exercise when the name and all portable settings agree. Mapping reuses the selected local exercise and its settings. Editing the incoming definition lets you give it a separate name and create it. An archived exercise can cause a name conflict and is unavailable for reuse. Imports require the active workout session to be finished or cancelled.

**Plans → Export program** saves active exercise definitions and workouts, their order, and weekday assignments. The exported starting weight is the exercise’s current planned weight. Export uses exercise names as portable keys, so an exported key is stable while the exercise name stays the same. Hand-authored keys can be any unique nonblank strings. The app exports a new set of keys from names when saving a document.

The export excludes archived records, database IDs, session history, outcomes, notes, and timestamps. Both actions use local app storage and the chosen document. Android accepts program files up to 2 MiB. See the [headless commands](headless-agent.md#program-import-and-export).
