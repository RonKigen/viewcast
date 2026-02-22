class RecordingSettings {
  final String resolution;
  final int bitrate;
  final int frameRate;
  final bool audioEnabled;

  RecordingSettings({
    this.resolution = 'Original',
    this.bitrate = 5000000, // 5 Mbps
    this.frameRate = 30,
    this.audioEnabled = false,
  });

  RecordingSettings copyWith({
    String? resolution,
    int? bitrate,
    int? frameRate,
    bool? audioEnabled,
  }) {
    return RecordingSettings(
      resolution: resolution ?? this.resolution,
      bitrate: bitrate ?? this.bitrate,
      frameRate: frameRate ?? this.frameRate,
      audioEnabled: audioEnabled ?? this.audioEnabled,
    );
  }

  Map<String, dynamic> toMap() {
    return {
      'resolution': resolution,
      'bitrate': bitrate,
      'frameRate': frameRate,
      'audioEnabled': audioEnabled,
    };
  }

  factory RecordingSettings.fromMap(Map<String, dynamic> map) {
    return RecordingSettings(
      resolution: map['resolution'] ?? 'Original',
      bitrate: map['bitrate'] ?? 5000000,
      frameRate: map['frameRate'] ?? 30,
      audioEnabled: map['audioEnabled'] ?? false,
    );
  }
}
