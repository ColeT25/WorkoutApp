# Build and verification

## Local checks

The fast verification layers are:

```powershell
./gradlew.bat :core:test :storage:test :workout-agent:test --no-daemon
./gradlew.bat :app:assembleDebug --no-daemon
```

The first command exercises the pure business rules and the real JDBC/SQLite headless workflow. The second produces:

`app/build/outputs/apk/debug/app-debug.apk`

That APK is a debug build suitable for local installation on an Android phone. Local builds use the machine's default debug key unless the stable-signing environment variables are configured.

## Headless process check

Package and run the actual JSONL process on Windows with:

```powershell
./gradlew.bat :workout-agent:installDist --no-daemon
./scripts/headless-smoke.ps1
```

The smoke script creates a temporary database, launches the generated agent executable, drives a complete workout over stdin, verifies progressive overload through structured state, and removes its temporary data.

## CI

`.github/workflows/verify.yml` runs the JVM tests on every push and pull request, builds the debug APK, and uploads it as the `workoutapp-debug-apk` artifact. Push builds restore a stable signing key from encrypted GitHub secrets and auto-increment the Android version code, so APKs from successive main-branch runs can update the prior GitHub-installed app. Pull-request builds use the runner's temporary debug key and are for verification only.

The stable signing key is intentionally not stored in Git. The required repository secrets are `WORKOUTAPP_KEYSTORE_BASE64`, `WORKOUTAPP_KEYSTORE_PASSWORD`, `WORKOUTAPP_KEY_ALIAS`, and `WORKOUTAPP_KEY_PASSWORD`. Keep an offline backup of the keystore; losing it would prevent future signed updates.

APKs from GitHub Actions runs before stable signing used ephemeral runner keys and cannot be updated by the new key. The first stable-signed APK therefore requires a one-time uninstall/reinstall; later push artifacts will update normally.

## Program document-picker smoke check

Use a fresh debug installation and the [generic program](examples/workout-program-v1.json). Keep this check separate from a phone’s existing WorkoutApp data.

1. Copy the sample to the test device’s Downloads folder. Open **Plans → Import program** and select it in the system picker.
2. Edit the incoming workout’s weekday or exercise order and cancel. The Plans list should show the same records as before.
3. Open the sample again and confirm the import. Check the workouts, weekday selections, and one rep target and one time target. Reopen the file to see exercise matches and workout-name conflicts.
4. Use **Plans → Export program** to save JSON. Open the exported file and verify that it contains exercise definitions, workout order, and weekdays. The same file can be imported into a fresh agent database.

The core and agent tests cover editable previews, conflict detection, preserved history, SQLite rollback on a late write failure, restart, and portable round-trip. A physical phone upgrade and document-provider behavior on that phone require device verification. The debug APK uses local debug signing when built without the stable signing configuration.

## Rep range and per-side smoke check

Use an isolated debug installation and generic exercises.

1. Create a three-set per-side rep range of 8–12 with a positive increase, and a two-set per-side timed hold. Add both to a workout.
2. Check that the active workout lists three sets of 8–12 reps per side and two sets of the hold duration per side. Mark the range **Within range** and the hold **Completed**, then finish. Confirm that only the hold’s weight increased.
3. Start a second session and mark the range **Upper target reached**. Finish and confirm that the range’s weight increased exactly once. Check that History distinguishes the two outcomes and retains the original targets after you edit the plan.
4. Export the program, use Android’s document picker to reopen it in import preview, and check both targets. Import the document into an empty headless database and compare its export.

The JVM checks cover progression, SQLite persistence and restart, legacy schema upgrades, and program transfer. The debug APK uses local signing unless stable signing is configured. Verify details of the physical phone’s document provider and stable-signed in-place updates on a test device.

## Movement ladder smoke check

Use an empty app installation on an Android emulator.

1. In **Plans**, create an exercise to own the ladder and at least two reusable movements. Open the owner and choose **Set up a movement ladder**. Add a rep range and a timed hold on separate rungs. Add the ladder owner to a workout.
2. Log the range within its bounds and finish. Start again and check that the same rung is selected. Reach the upper target on every set, select **Advance to the next rung when I finish**, and finish.
3. Start again and check the timed hold and **Final rung** label. Choose an easier rung for this workout. After finishing, start another workout to verify that it uses the timed hold. Check that History records the movement, target, and rung performed in each session.
4. Export the plan from Android's **Plans** screen and open it in import preview. Check the linked movements, targets, and current rung. An empty headless database can import the same file and export it back.

The automated Android UI test runs with `bash ./gradlew :app:connectedDebugAndroidTest` on an isolated emulator with a fresh app installation. The JVM and headless tests cover SQLite migration, reopening a database, program round-trip and reconciliation.
