# Contributing to Nibble

Keep each change focused on one problem a reader can reproduce. Use invented
books and notes. Keep private reading data, screenshots, signing material and
machine settings out of Git. This checkout is local only. Do not push it.

## Build on a clean machine

Install a JDK compatible with the Gradle wrapper, Android SDK Platform 37.1,
Build Tools 37.0.0 and platform-tools. The app targets Java 17 and runs on
Android 7.0 or newer. Set JAVA_HOME and ANDROID_HOME. The first build needs
access to the dependency repositories. Reading works offline.

From the repository root in Bash, use the checked-in wrapper. In PowerShell,
replace android/gradlew with android/gradlew.bat. On Windows,
scripts/turn.sh build COMMAND keeps two builds from running at once.

~~~sh
python3 scripts/checks/format_sources.py
android/gradlew -p android :app:assembleDebug
android/gradlew -p android :app:testDebugUnitTest -PfastHost=true
android/gradlew -p android :app:testDebugUnitTest :app:lintDebug
~~~

The debug APK is in android/app/build/outputs/apk/debug/. The fast and full
test runs use the same Gradle task with different filters. Run them separately.

## Choose the smallest useful test

- Use a plain JVM test for parsing, validation, ordering and state transitions.
  Start a bug fix with a test that fails for the reported reason.
- Use the full host suite for Room, migrations, Robolectric and stress tests.
  Add AndroidHostTest or StressTest as the JUnit category where appropriate.
  Neither host run requires a device.
- Use instrumentation for Android storage, rendering, gestures and lifecycle
  behavior. Run the five journeys with `scripts/check.sh smoke`.
  They need Python 3.12 or newer with Pillow.
  Keep waits tied to observable state. Never clear a personal app or run
  connected tasks against every attached device.
- Preserve EPUB byte identity, source word positions, local-only storage and
  existing backups. A changed table needs a new database version, a migration
  and a test that old data survives.

## Review the change

Use the repository EditorConfig. Run python3 scripts/checks/format_sources.py
with --write to normalize trailing whitespace and final newlines in tracked
Kotlin and workflow files. Fix indentation tabs manually. Inspect the diff,
especially multiline strings. Kotlin warnings fail the build. Android lint
also checks API usage, resource cleanup and threading.

Include the reader impact, test results and anything unverified. For UI
work, add pictures from before and after. Run `scripts/check.sh fast` after a
small change and `scripts/check.sh` when it is done.
Run `scripts/ready.sh NAME` before merging and `scripts/ready.sh NAME ci` afterwards.

By contributing, you agree to license your work under the project's
[GNU General Public License, version 3](LICENSE).
