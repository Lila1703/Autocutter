# Autocutter

An Android app that cuts long tripod recordings down to the scenes where something moves. It is made for videos where the camera stands still and nobody is in the picture most of the time.

- Finds scenes with motion automatically
- Shows them for review and correction before exporting
- Exports one combined video or separate clips without quality loss
- Works entirely on the phone and never changes the original

## Requirements

**Phone:** Android 10 or newer

**Computer for building:**
- JDK 17 or newer (developed with JDK 20)
- Android SDK with accepted licenses. Gradle downloads missing parts such as platform 37.1 during the first build.

Android Studio is not required. The commands below are for PowerShell on Windows. On macOS and Linux, use `./gradlew` instead of `.\gradlew`.

## Installation

### 1. Set up the project

Gradle needs to find the JDK and the Android SDK. Adjust the paths if necessary:

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-20"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
```

Instead of setting `ANDROID_HOME`, you can put the SDK path in a `local.properties` file in the project folder:

```properties
sdk.dir=C\:/Users/NAME/AppData/Local/Android/Sdk
```

### 2. Prepare the phone

1. In the settings, open "About phone" and tap the build number seven times. This unlocks the developer options.
2. Turn on **USB debugging** in the developer options.
3. Connect the phone via USB and confirm the prompt on the phone.

### 3. Build and install

```powershell
.\gradlew installDebug
```

The first build takes longer because Gradle downloads everything it needs. Running the command again updates the app and keeps your settings.

### Alternative without USB

```powershell
.\gradlew assembleDebug
```

Then copy `app/build/outputs/apk/debug/app-debug.apk` to the phone, tap it there and allow installation from an unknown source.

## Usage

1. **Select a video.** The analysis keeps running if you leave the app.
2. **Review the scenes.**
   - Tap a scene to play it
   - Uncheck a scene to leave it out
   - Drag the handles in the timeline to change its start and end
   - "Add scene here" creates a new scene at the current position
3. **Export.** The results are in your gallery under `Movies/Autocutter`.

### Settings

| Setting | Default | Meaning |
|---|---|---|
| Sensitivity | 40% | Higher values also find small movements, lower values only large ones |
| Padding | 0 s | Extra time before and after each scene |
| Max pause | 0 s | Pauses up to this length do not split a scene |

"Apply" recalculates the scenes. "Save as default" uses the entered values for all new videos.

### If the result is not right

| Problem | Solution |
|---|---|
| Scenes are missing | Increase the sensitivity |
| Too many scenes | Lower the sensitivity |
| Many short snippets | Increase "Max pause" |
| Scenes seem cut off | Increase the padding |

## Limitations

- **Cutting accuracy:** Cuts are only made at keyframes, which phone videos usually have about once per second. Scenes may therefore start a little earlier or end a little later than set.
- **Very short movements:** The analysis checks about one to two frames per second. Anything that happens entirely in between is missed.
- **Moving background:** The app detects motion, not people. Trees, water or cars may count as a scene.
- **Number of scenes:** At most 500 per export.

## How detection works

Where possible, the app only reads the keyframes. It shrinks each frame to a brightness grid of 96 × 54 cells and compares it with the previous frame and with the typical background of the surrounding minutes. This way, someone who briefly stands still is still detected. Changes in overall brightness, for example from auto exposure, are compensated for.

The export copies the original data into a new MP4 file without re-encoding it.

## Development

Kotlin, Jetpack Compose, Media3 and WorkManager. The code is in `app/src/main/java/de/linus/autocutter/`:

| Folder | Contents |
|---|---|
| `analysis/` | Reading frames, scoring motion, building scenes |
| `export/` | Cutting and saving |
| `ui/` | User interface |

Unit tests:

```powershell
.\gradlew testDebugUnitTest
```

Device tests, preferably on an emulator:

```powershell
.\gradlew connectedDebugAndroidTest
```

> **Warning:** The device tests run on all connected devices. Gradle normally uninstalls the app afterwards, which deletes its saved settings.

The test for files larger than 4 GB needs about 5 GB of free storage and only runs on request:

```powershell
.\gradlew connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.large=true"
```
