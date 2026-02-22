import 'package:flutter/material.dart';
import '../services/settings_service.dart';
import '../models/recording_settings.dart';

class SettingsScreen extends StatefulWidget {
  const SettingsScreen({super.key});

  @override
  State<SettingsScreen> createState() => _SettingsScreenState();
}

class _SettingsScreenState extends State<SettingsScreen> {
  final SettingsService _settingsService = SettingsService();
  RecordingSettings _settings = RecordingSettings(); // Initialize with default
  bool _isLoading = true;

  @override
  void initState() {
    super.initState();
    _loadSettings();
  }

  Future<void> _loadSettings() async {
    await _settingsService.loadSettings();
    setState(() {
      _settings = _settingsService.currentSettings;
      _isLoading = false;
    });
  }

  Future<void> _saveSettings() async {
    await _settingsService.saveSettings(_settings);
    if (mounted) {
      ScaffoldMessenger.of(
        context,
      ).showSnackBar(const SnackBar(content: Text('Settings saved!')));
    }
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('Settings'),
        backgroundColor: Theme.of(context).colorScheme.inversePrimary,
      ),
      body: _isLoading
          ? const Center(child: CircularProgressIndicator())
          : ListView(
              padding: const EdgeInsets.all(16),
              children: [
                // Audio Section
                const Text(
                  'Audio',
                  style: TextStyle(fontSize: 20, fontWeight: FontWeight.bold),
                ),
                const SizedBox(height: 8),
                Card(
                  child: SwitchListTile(
                    title: const Text('Record Internal Audio'),
                    subtitle: const Text(
                      'Capture app sounds (Instagram, games, etc.)',
                    ),
                    value: _settings.audioEnabled,
                    onChanged: (value) {
                      setState(() {
                        _settings = _settings.copyWith(audioEnabled: value);
                      });
                      _saveSettings();
                    },
                    secondary: const Icon(Icons.volume_up),
                  ),
                ),
                const SizedBox(height: 24),

                // Video Quality Section
                const Text(
                  'Video Quality',
                  style: TextStyle(fontSize: 20, fontWeight: FontWeight.bold),
                ),
                const SizedBox(height: 8),
                Card(
                  child: Column(
                    children: [
                      ListTile(
                        leading: const Icon(Icons.high_quality),
                        title: const Text('Resolution'),
                        subtitle: Text(_settings.resolution),
                        trailing: const Icon(Icons.arrow_forward_ios, size: 16),
                        onTap: () => _showResolutionPicker(),
                      ),
                      const Divider(height: 1),
                      ListTile(
                        leading: const Icon(Icons.speed),
                        title: const Text('Bitrate'),
                        subtitle: Text('${_settings.bitrate ~/ 1000000} Mbps'),
                        trailing: const Icon(Icons.arrow_forward_ios, size: 16),
                        onTap: () => _showBitratePicker(),
                      ),
                      const Divider(height: 1),
                      ListTile(
                        leading: const Icon(Icons.videocam),
                        title: const Text('Frame Rate'),
                        subtitle: Text('${_settings.frameRate} FPS'),
                        trailing: const Icon(Icons.arrow_forward_ios, size: 16),
                        onTap: () => _showFrameRatePicker(),
                      ),
                    ],
                  ),
                ),
                const SizedBox(height: 24),

                // Info Section
                Card(
                  color: Colors.blue.shade50,
                  child: Padding(
                    padding: const EdgeInsets.all(16),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            Icon(
                              Icons.info_outline,
                              color: Colors.blue.shade700,
                            ),
                            const SizedBox(width: 8),
                            Text(
                              'Tips',
                              style: TextStyle(
                                fontSize: 16,
                                fontWeight: FontWeight.bold,
                                color: Colors.blue.shade700,
                              ),
                            ),
                          ],
                        ),
                        const SizedBox(height: 8),
                        const Text(
                          '• Higher bitrate = better quality but larger file size\n'
                          '• 1080p recommended for most devices\n'
                          '• 60 FPS for smooth gaming recordings\n'
                          '• Internal audio captures app sounds, not microphone',
                          style: TextStyle(fontSize: 14),
                        ),
                      ],
                    ),
                  ),
                ),
              ],
            ),
    );
  }

  void _showResolutionPicker() {
    showDialog(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('Select Resolution'),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            _buildResolutionOption('Original', 'Device native resolution'),
            _buildResolutionOption('1080p', '1920x1080 (Full HD)'),
            _buildResolutionOption('720p', '1280x720 (HD)'),
            _buildResolutionOption('480p', '854x480 (SD)'),
          ],
        ),
      ),
    );
  }

  Widget _buildResolutionOption(String resolution, String description) {
    return RadioListTile<String>(
      title: Text(resolution),
      subtitle: Text(description),
      value: resolution,
      groupValue: _settings.resolution,
      onChanged: (value) {
        setState(() {
          _settings = _settings.copyWith(resolution: value!);
        });
        _saveSettings();
        Navigator.pop(context);
      },
    );
  }

  void _showBitratePicker() {
    showDialog(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('Select Bitrate'),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            _buildBitrateOption(10000000, 'High', '10 Mbps - Best quality'),
            _buildBitrateOption(5000000, 'Medium', '5 Mbps - Balanced'),
            _buildBitrateOption(2500000, 'Low', '2.5 Mbps - Smaller files'),
          ],
        ),
      ),
    );
  }

  Widget _buildBitrateOption(int bitrate, String label, String description) {
    return RadioListTile<int>(
      title: Text(label),
      subtitle: Text(description),
      value: bitrate,
      groupValue: _settings.bitrate,
      onChanged: (value) {
        setState(() {
          _settings = _settings.copyWith(bitrate: value!);
        });
        _saveSettings();
        Navigator.pop(context);
      },
    );
  }

  void _showFrameRatePicker() {
    showDialog(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('Select Frame Rate'),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            _buildFrameRateOption(60, 'Smooth', '60 FPS - Gaming'),
            _buildFrameRateOption(30, 'Standard', '30 FPS - General use'),
            _buildFrameRateOption(24, 'Cinematic', '24 FPS - Film look'),
          ],
        ),
      ),
    );
  }

  Widget _buildFrameRateOption(int fps, String label, String description) {
    return RadioListTile<int>(
      title: Text(label),
      subtitle: Text(description),
      value: fps,
      groupValue: _settings.frameRate,
      onChanged: (value) {
        setState(() {
          _settings = _settings.copyWith(frameRate: value!);
        });
        _saveSettings();
        Navigator.pop(context);
      },
    );
  }
}
