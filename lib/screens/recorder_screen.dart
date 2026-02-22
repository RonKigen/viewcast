import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import '../services/recording_service.dart';
import '../services/settings_service.dart';

class RecorderScreen extends StatefulWidget {
  const RecorderScreen({super.key});

  @override
  State<RecorderScreen> createState() => _RecorderScreenState();
}

class _RecorderScreenState extends State<RecorderScreen> {
  final RecordingService _recordingService = RecordingService();
  final SettingsService _settingsService = SettingsService();

  bool isRecording = false;
  bool isPaused = false;
  String statusMessage = 'Ready to record';
  String? lastVideoPath;

  @override
  void initState() {
    super.initState();
    _loadSettings();
  }

  Future<void> _loadSettings() async {
    await _settingsService.loadSettings();
  }

  Future<void> _checkAndRequestOverlayPermission() async {
    try {
      final hasPermission = await RecordingService.platform.invokeMethod<bool>(
        'hasOverlayPermission',
      );
      if (hasPermission != true) {
        // Show explanation dialog first
        if (!mounted) return;
        final shouldRequest = await showDialog<bool>(
          context: context,
          builder: (context) => AlertDialog(
            title: const Text('Overlay Permission'),
            content: const Text(
              'ViewCast needs permission to display a floating control bubble '
              'on top of other apps while recording.\n\n'
              'This lets you pause/resume/stop recording without switching back to the app.',
            ),
            actions: [
              TextButton(
                onPressed: () => Navigator.pop(context, false),
                child: const Text('Skip'),
              ),
              TextButton(
                onPressed: () => Navigator.pop(context, true),
                child: const Text('Grant Permission'),
              ),
            ],
          ),
        );
        if (shouldRequest == true) {
          await RecordingService.platform.invokeMethod(
            'requestOverlayPermission',
          );
        }
      }
    } catch (e) {
      // Non-fatal — recording still works without overlay
    }
  }

  Future<void> _startRecording() async {
    try {
      // Request overlay permission if not granted yet
      await _checkAndRequestOverlayPermission();

      final settings = _settingsService.currentSettings;
      final result = await _recordingService.startRecording(settings);

      if (result) {
        setState(() {
          isRecording = true;
          isPaused = false;
          statusMessage = 'Recording...';
        });
      }
    } on PlatformException catch (e) {
      setState(() {
        statusMessage = 'Error: ${e.message ?? "Unknown error"}';
      });

      // Show a dialog to help the user understand permission requirements
      if (mounted) {
        String title = 'Permission Required';
        String content = '';

        if (e.code == 'PERMISSION_DENIED') {
          content =
              'To record your screen, you must allow screen capture.\n\n'
              'When you tap "Start Recording" again, a system dialog will appear. '
              'Please tap "Start now" to grant permission.';
        } else if (e.code == 'AUDIO_PERMISSION_DENIED') {
          content =
              'Audio permission is required for internal audio capture.\n\n'
              'Please grant the permission, or disable "Record Internal Audio" in Settings.';
        }

        if (content.isNotEmpty) {
          showDialog(
            context: context,
            builder: (context) => AlertDialog(
              title: Text(title),
              content: Text(content),
              actions: [
                TextButton(
                  onPressed: () => Navigator.pop(context),
                  child: const Text('OK'),
                ),
              ],
            ),
          );
        }
      }
    } catch (e) {
      setState(() {
        statusMessage = 'Error: $e';
      });
    }
  }

  Future<void> _pauseRecording() async {
    try {
      await _recordingService.pauseRecording();
      setState(() {
        isPaused = true;
        statusMessage = 'Paused';
      });
    } catch (e) {
      setState(() {
        statusMessage = 'Failed to pause: $e';
      });
    }
  }

  Future<void> _resumeRecording() async {
    try {
      await _recordingService.resumeRecording();
      setState(() {
        isPaused = false;
        statusMessage = 'Recording...';
      });
    } catch (e) {
      setState(() {
        statusMessage = 'Failed to resume: $e';
      });
    }
  }

  Future<void> _stopRecording() async {
    try {
      final path = await _recordingService.stopRecording();

      if (path != null && path.isNotEmpty) {
        setState(() {
          isRecording = false;
          isPaused = false;
          statusMessage = 'Recording saved!';
          lastVideoPath = path;
        });

        if (mounted) {
          ScaffoldMessenger.of(context).showSnackBar(
            SnackBar(
              content: Text('Video saved: ${path.split('/').last}'),
              duration: const Duration(seconds: 3),
            ),
          );
        }
      } else {
        setState(() {
          isRecording = false;
          isPaused = false;
          statusMessage = 'No recording was saved';
        });
      }
    } catch (e) {
      setState(() {
        isRecording = false;
        isPaused = false;
        statusMessage = 'Error stopping: $e';
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('ViewCast Screen Recorder'),
        backgroundColor: Theme.of(context).colorScheme.inversePrimary,
      ),
      body: Center(
        child: Padding(
          padding: const EdgeInsets.all(24.0),
          child: Column(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              Icon(
                isRecording
                    ? (isPaused
                          ? Icons.pause_circle
                          : Icons.fiber_manual_record)
                    : Icons.videocam,
                size: 120,
                color: isRecording
                    ? (isPaused ? Colors.orange : Colors.red)
                    : Colors.deepPurple,
              ),
              const SizedBox(height: 40),
              Text(
                statusMessage,
                style: Theme.of(context).textTheme.titleLarge,
                textAlign: TextAlign.center,
              ),
              const SizedBox(height: 20),
              if (_settingsService.currentSettings.audioEnabled)
                const Row(
                  mainAxisAlignment: MainAxisAlignment.center,
                  children: [
                    Icon(Icons.volume_up, size: 16, color: Colors.green),
                    SizedBox(width: 4),
                    Text(
                      'Internal Audio ON',
                      style: TextStyle(color: Colors.green),
                    ),
                  ],
                ),
              const SizedBox(height: 40),
              if (!isRecording)
                ElevatedButton.icon(
                  onPressed: _startRecording,
                  icon: const Icon(Icons.play_arrow, size: 32),
                  label: const Text(
                    'Start Recording',
                    style: TextStyle(fontSize: 18),
                  ),
                  style: ElevatedButton.styleFrom(
                    backgroundColor: Colors.green,
                    foregroundColor: Colors.white,
                    padding: const EdgeInsets.symmetric(
                      horizontal: 40,
                      vertical: 20,
                    ),
                  ),
                )
              else ...[
                Row(
                  mainAxisAlignment: MainAxisAlignment.center,
                  children: [
                    if (!isPaused)
                      ElevatedButton.icon(
                        onPressed: _pauseRecording,
                        icon: const Icon(Icons.pause, size: 28),
                        label: const Text('Pause'),
                        style: ElevatedButton.styleFrom(
                          backgroundColor: Colors.orange,
                          foregroundColor: Colors.white,
                          padding: const EdgeInsets.symmetric(
                            horizontal: 30,
                            vertical: 16,
                          ),
                        ),
                      )
                    else
                      ElevatedButton.icon(
                        onPressed: _resumeRecording,
                        icon: const Icon(Icons.play_arrow, size: 28),
                        label: const Text('Resume'),
                        style: ElevatedButton.styleFrom(
                          backgroundColor: Colors.blue,
                          foregroundColor: Colors.white,
                          padding: const EdgeInsets.symmetric(
                            horizontal: 30,
                            vertical: 16,
                          ),
                        ),
                      ),
                    const SizedBox(width: 16),
                    ElevatedButton.icon(
                      onPressed: _stopRecording,
                      icon: const Icon(Icons.stop, size: 28),
                      label: const Text('Stop'),
                      style: ElevatedButton.styleFrom(
                        backgroundColor: Colors.red,
                        foregroundColor: Colors.white,
                        padding: const EdgeInsets.symmetric(
                          horizontal: 30,
                          vertical: 16,
                        ),
                      ),
                    ),
                  ],
                ),
              ],
              const SizedBox(height: 20),
              if (lastVideoPath != null)
                Card(
                  child: Padding(
                    padding: const EdgeInsets.all(16.0),
                    child: Column(
                      children: [
                        const Icon(
                          Icons.check_circle,
                          color: Colors.green,
                          size: 48,
                        ),
                        const SizedBox(height: 8),
                        const Text('Video saved!'),
                        const SizedBox(height: 4),
                        Text(
                          lastVideoPath!,
                          style: const TextStyle(
                            fontSize: 12,
                            fontWeight: FontWeight.bold,
                          ),
                          textAlign: TextAlign.center,
                        ),
                      ],
                    ),
                  ),
                ),
            ],
          ),
        ),
      ),
    );
  }
}
