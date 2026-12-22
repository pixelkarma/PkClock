# PkClock

Set one-time alarms, schedule weekly reminders, or spin the nap dial for up to an hour. Choose a clock face and tune the sound, vibration, snoozes and retries for each alarm.

By **pixelkarma** · [Download Android APK](https://github.com/pixelkarma/PkClock/releases/latest) · [License](LICENSE.md)

## First use

Allow notifications, exact alarms and full-screen alerts when prompted. Check the system alarm volume and Do Not Disturb settings. Try a short alarm with the screen locked before relying on it. On an unlocked phone, tap the ringing notification to open the dial.

The inner dots mark alarms in the next 12 hours. The outer dots cover the following 12 hours. Swipe left at least halfway across a row to delete it. Skip next preserves a weekly schedule and can be undone until the skipped time.

Tap the center to snooze. Drag the arrow around the dial in either direction to dismiss. Persistent retries immediately up to ten times. Shorter snoozes are optional for every preset. A one-time alarm disappears after dismissal or its last unanswered attempt.

## Building

Use Java 17 and Android SDK 35. Run `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` to build and check the app. Run `./sign.sh` to build a signed release with the existing local key. Keep the signing key and password outside Git and back them up securely.
