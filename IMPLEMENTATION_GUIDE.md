# ViewCast - Screen Recorder Implementation Guide

## 🎯 Overview

ViewCast is a screen recorder app built with **Flutter + Kotlin**, combining beautiful UI with powerful native Android capabilities.

## 🏗️ Architecture

```
┌─────────────────────────────────────┐
│     Flutter (Dart) - UI Layer       │
│  - Start/Stop buttons               │
│  - Status display                   │
│  - Video path feedback              │
└──────────────┬──────────────────────┘
               │
        Method Channel
     "com.example.viewcast/screen"
               │
┌──────────────▼──────────────────────┐
│   Kotlin - Native Android Layer     │
│  - MainActivity (Bridge Handler)    │
│  - ScreenRecordService              │
│  - MediaProjection API              │
└─────────────────────────────────────┘
```

## 📁 Project Structure

```
viewcast/
├── lib/
│   └── main.dart                    # Flutter UI + Method Channel
├── android/
│   └── app/
│       ├── src/main/
│       │   ├── kotlin/com/example/viewcast/
│       │   │   ├── MainActivity.kt           # Method Channel Handler
│       │   │   └── ScreenRecordService.kt    # Screen Recording Service
│       │   └── AndroidManifest.xml          # Permissions & Service Config
│       └── build.gradle.kts                 # Build Configuration
```

## 🔧 What Was Implemented

### 1. Flutter UI (`main.dart`)
- ✅ Clean, modern Material 3 design
- ✅ Start/Stop recording buttons
- ✅ Real-time status updates
- ✅ Video save location display
- ✅ Method Channel communication with Kotlin

### 2. MainActivity (`MainActivity.kt`)
- ✅ Method Channel listener (`com.example.viewcast/screen`)
- ✅ MediaProjection permission request
- ✅ Service lifecycle management
- ✅ Result callbacks to Flutter

### 3. ScreenRecordService (`ScreenRecordService.kt`)
- ✅ Foreground Service with notification
- ✅ MediaProjection + VirtualDisplay setup
- ✅ MediaRecorder configuration (H.264, 30fps, 5Mbps)
- ✅ Automatic screen resolution detection
- ✅ Video file management

### 4. Permissions (`AndroidManifest.xml`)
- ✅ WRITE_EXTERNAL_STORAGE (for saving videos)
- ✅ FOREGROUND_SERVICE
- ✅ FOREGROUND_SERVICE_MEDIA_PROJECTION (Android 14+)
- ✅ POST_NOTIFICATIONS (for foreground notification)
- ✅ Service registration with `mediaProjection` type

### 5. Build Configuration
- ✅ minSdk = 21 (required for MediaProjection API)
- ✅ Kotlin JVM target 11

## 🚀 How to Run

1. **Ensure you have Flutter installed:**
   ```bash
   flutter doctor
   ```

2. **Get dependencies:**
   ```bash
   flutter pub get
   ```

3. **Connect an Android device or start an emulator**

4. **Run the app:**
   ```bash
   flutter run
   ```

## 📱 How to Use

1. **Grant Permissions**: When you tap "Start Recording", Android will ask for screen recording permission
2. **Start Recording**: Confirm the permission dialog
3. **Recording Active**: You'll see a notification showing recording is in progress
4. **Stop Recording**: Return to the app and tap "Stop Recording"
5. **Video Saved**: The app will display where your video was saved

## 📂 Video Location

Videos are saved to:
```
/storage/emulated/0/Android/data/com.example.viewcast/files/ViewCast_[timestamp].mp4
```

## 🔑 Key Features

### Method Channel Communication
```dart
// Flutter -> Kotlin
await platform.invokeMethod('start');
await platform.invokeMethod('stop');
```

```kotlin
// Kotlin handling
when (call.method) {
    "start" -> startScreenCapture()
    "stop" -> stopRecording(result)
}
```

### Foreground Service
- Keeps recording active even when app is in background
- Shows persistent notification (required by Android)
- Automatically cleans up resources when stopped

### MediaProjection API
- Captures screen content at hardware level
- Records at native resolution and 30fps
- H.264 encoding for compatibility
- 5 Mbps bitrate for quality

## 🛠️ Technical Details

### Recording Specifications
- **Video Codec**: H.264
- **Container**: MPEG-4 (.mp4)
- **Frame Rate**: 30 FPS
- **Bitrate**: 5 Mbps
- **Resolution**: Matches device screen

### Android Versions
- **Minimum SDK**: 21 (Android 5.0 Lollipop)
- **Target SDK**: Latest
- **Tested on**: Android 5.0 - 14+

### Permissions Handling
- MediaProjection doesn't need manifest permission (runtime only)
- Foreground service type `mediaProjection` required for Android 14+
- Storage permissions for saving videos (scoped storage on Android 10+)

## 🐛 Common Issues & Solutions

### Issue: "Permission Denied"
**Solution**: Make sure to accept the screen capture dialog when it appears

### Issue: "Service crashes"
**Solution**: Ensure you have FOREGROUND_SERVICE permission in manifest

### Issue: "Video file not found"
**Solution**: Check app-specific storage directory (no special storage permissions needed on Android 10+)

### Issue: "Recording stops when app closes"
**Solution**: Verify foreground service notification is showing (required)

## 🔄 How It Works

1. **User taps "Start"** → Flutter sends message via Method Channel
2. **MainActivity receives** → Requests MediaProjection permission
3. **User grants permission** → MainActivity starts ScreenRecordService
4. **Service starts** → Creates foreground notification
5. **Service initializes** → Sets up MediaRecorder, VirtualDisplay
6. **Recording begins** → Screen content captured to MP4 file
7. **User taps "Stop"** → Flutter sends stop message
8. **Service stops** → Cleans up resources, finalizes video
9. **Flutter receives path** → Displays success with file location

## 🎓 Learning Points

This project demonstrates:
- ✅ **Hybrid App Development**: Clean separation between UI (Flutter) and native code (Kotlin)
- ✅ **Platform Channels**: Bidirectional communication Dart ↔ Kotlin
- ✅ **Android Services**: Foreground service lifecycle management
- ✅ **Media APIs**: MediaProjection, MediaRecorder, VirtualDisplay
- ✅ **Permissions**: Runtime permission handling
- ✅ **Modern Android**: Compliance with Android 14 requirements

## 📚 Next Steps (Future Enhancements)

- [ ] Add audio recording (internal audio or microphone)
- [ ] Quality settings (resolution, bitrate, fps)
- [ ] Video gallery to view recorded videos
- [ ] Pause/Resume functionality
- [ ] Drawing tools while recording
- [ ] Countdown timer before start
- [ ] Trim/edit recorded videos

## 📖 References

- [MediaProjection API Documentation](https://developer.android.com/reference/android/media/projection/MediaProjection)
- [Flutter Platform Channels](https://docs.flutter.dev/development/platform-integration/platform-channels)
- [Android Foreground Services](https://developer.android.com/guide/components/foreground-services)

---

**Built with ❤️ using Flutter & Kotlin**
