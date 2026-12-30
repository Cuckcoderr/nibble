# Nibble

Nibble is a free EPUB reader for Android. It works offline, needs no account
and keeps your books and notes on your phone.

## What it does

- Opens at the passage where you stopped.
- Saves highlights, notes, bookmarks and a journal.
- Searches your books, notes and journal.
- Looks up English words in a built-in dictionary.
- Tracks reading time and goals.
- Saves a backup file that you can restore on another phone.

Nibble needs Android 7.0 or newer. It opens reflowable EPUB files without DRM.

## Build

Install a JDK and the Android SDK, then run this in Bash:

```sh
android/gradlew -p android :app:assembleDebug
```

The app is saved in `android/app/build/outputs/apk/debug/`. See
[CONTRIBUTING.md](CONTRIBUTING.md) for setup, tests and code style.

## License

Nibble is licensed under the [GNU General Public License, version 3](LICENSE).
Bundled parts keep their own licenses:
[fonts](android/app/src/main/assets/font_notices/),
[dictionary](android/app/src/main/assets/dictionaries/edition/CREDITS.md) and
[AndroidSVG](android/app/src/main/assets/library_notices/androidsvg.txt).
