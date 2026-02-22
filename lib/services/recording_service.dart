import 'package:flutter/services.dart';
import '../models/recording_settings.dart';

class RecordingService {
  static const platform = MethodChannel('com.example.viewcast/screen');

  Future<bool> startRecording(RecordingSettings settings) async {
    try {
      final result = await platform.invokeMethod('start', settings.toMap());
      return result == true;
    } on PlatformException catch (e) {
      print("Failed to start recording: '${e.message}'");
      rethrow;
    }
  }

  Future<void> pauseRecording() async {
    try {
      await platform.invokeMethod('pause');
    } on PlatformException catch (e) {
      print("Failed to pause recording: '${e.message}'");
      rethrow;
    }
  }

  Future<void> resumeRecording() async {
    try {
      await platform.invokeMethod('resume');
    } on PlatformException catch (e) {
      print("Failed to resume recording: '${e.message}'");
      rethrow;
    }
  }

  Future<String?> stopRecording() async {
    try {
      final result = await platform.invokeMethod<String>('stop');
      return result;
    } on PlatformException catch (e) {
      print("Failed to stop recording: '${e.message}'");
      rethrow;
    }
  }
}
