import 'package:flutter/services.dart';
import 'dart:convert';
import '../models/recording_settings.dart';

class SettingsService {
  static const platform = MethodChannel('com.example.viewcast/settings');

  RecordingSettings _currentSettings = RecordingSettings();

  RecordingSettings get currentSettings => _currentSettings;

  Future<void> loadSettings() async {
    try {
      final result = await platform.invokeMethod<String>('getSettings');
      if (result != null) {
        final map = json.decode(result);
        _currentSettings = RecordingSettings.fromMap(map);
      }
    } catch (e) {
      print('Failed to load settings: $e');
      _currentSettings = RecordingSettings();
    }
  }

  Future<void> saveSettings(RecordingSettings settings) async {
    try {
      _currentSettings = settings;
      final jsonString = json.encode(settings.toMap());
      await platform.invokeMethod('saveSettings', {'settings': jsonString});
    } catch (e) {
      print('Failed to save settings: $e');
    }
  }
}
