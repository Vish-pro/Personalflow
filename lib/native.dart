import 'package:flutter/services.dart';

/// Setup state read from Android.
class FlowStatus {
  const FlowStatus({
    required this.serviceOn,
    required this.serviceRunning,
    required this.mic,
    required this.hasKey,
    required this.consent,
  });

  factory FlowStatus.fromMap(Map<Object?, Object?> m) => FlowStatus(
        serviceOn: m['serviceOn'] == true,
        serviceRunning: m['serviceRunning'] == true,
        mic: m['mic'] == true,
        hasKey: m['hasKey'] == true,
        consent: m['consent'] == true,
      );

  static const empty = FlowStatus(
    serviceOn: false,
    serviceRunning: false,
    mic: false,
    hasKey: false,
    consent: false,
  );

  final bool serviceOn;
  final bool serviceRunning;
  final bool mic;
  final bool hasKey;
  final bool consent;

  int get stepsLeft =>
      [consent, hasKey, serviceOn, mic].where((done) => !done).length;
}

/// Settings stored on the phone, shared with the bubble.
class FlowSettings {
  const FlowSettings({
    required this.enabled,
    required this.tone,
    required this.voiceLang,
    required this.model,
    required this.quality,
    required this.customModel,
    required this.apps,
    this.allApps = true,
    this.hidden = const [],
    this.bubbleMoved = false,
  });

  factory FlowSettings.fromMap(Map<Object?, Object?> m) => FlowSettings(
        enabled: m['enabled'] != false,
        tone: (m['tone'] as String?) ?? 'semi_formal',
        voiceLang: (m['voiceLang'] as String?) ?? 'english',
        model: (m['model'] as String?) ?? defaultModel,
        quality: (m['quality'] as String?) ?? 'balanced',
        customModel: (m['customModel'] as String?) ?? '',
        apps: ((m['apps'] as List<Object?>?) ?? const <Object?>[])
            .whereType<String>()
            .toList(),
        bubbleMoved: m['bubbleMoved'] == true,
        allApps: m['allApps'] != false,
        hidden: ((m['hidden'] as List<Object?>?) ?? const <Object?>[]).whereType<String>().toList(),
      );

  static const defaultModel = 'gemini-3.8-flash';

  final bool enabled;
  final String tone;
  final bool bubbleMoved;
  final String voiceLang;
  final String model;
  final String quality;
  final String customModel;
  final List<String> apps;
  final bool allApps;
  final List<String> hidden;
}

/// Thin wrapper over the "personalflow/native" channel in MainActivity.
class Native {
  Native._();

  static const _ch = MethodChannel('personalflow/native');

  static Future<FlowStatus> status() async {
    final m = await _ch.invokeMapMethod<Object?, Object?>('status');
    return m == null ? FlowStatus.empty : FlowStatus.fromMap(m);
  }

  static Future<FlowSettings> settings() async {
    final m = await _ch.invokeMapMethod<Object?, Object?>('getSettings');
    return FlowSettings.fromMap(m ?? const <Object?, Object?>{});
  }

  static Future<FlowSettings> save(Map<String, Object?> values) async {
    final m = await _ch.invokeMapMethod<Object?, Object?>('saveSettings', values);
    return FlowSettings.fromMap(m ?? const <Object?, Object?>{});
  }

  static Future<bool> setApiKey(String? key) async =>
      (await _ch.invokeMethod<bool>('setApiKey', {'key': key})) ?? false;

  /// Returns "ok" or a message saying what went wrong.
  static Future<String> testKey(String key) async =>
      (await _ch.invokeMethod<String>('testKey', {'key': key})) ??
      'That key did not work.';

  static Future<void> openAccessibilitySettings() =>
      _ch.invokeMethod<void>('openAccessibilitySettings');

  static Future<void> openAppInfo() => _ch.invokeMethod<void>('openAppInfo');

  static Future<void> openUrl(String url) =>
      _ch.invokeMethod<void>('openUrl', {'url': url});

  static Future<bool> requestMic() async =>
      (await _ch.invokeMethod<bool>('requestMic')) ?? false;
}

/// Tones offered in the app and in the bubble. Ids match the Kotlin side.
const tones = <(String, String)>[
  ('formal', 'Formal'),
  ('semi_formal', 'Semi-formal'),
  ('casual', 'Casual'),
  ('friendly', 'Friendly'),
  ('short', 'Short'),
];

/// Chat apps with friendly names, for the Apps screen.
const knownApps = <(String, String)>[
  ('com.whatsapp', 'WhatsApp'),
  ('com.whatsapp.w4b', 'WhatsApp Business'),
  ('org.telegram.messenger', 'Telegram'),
  ('com.google.android.apps.messaging', 'Google Messages'),
  ('com.samsung.android.messaging', 'Samsung Messages'),
  ('com.google.android.gm', 'Gmail'),
  ('com.instagram.android', 'Instagram'),
  ('com.linkedin.android', 'LinkedIn'),
  ('com.Slack', 'Slack'),
  ('com.microsoft.teams', 'Microsoft Teams'),
  ('com.facebook.orca', 'Messenger'),
  ('com.discord', 'Discord'),
  ('com.reddit.frontpage', 'Reddit'),
  ('com.anthropic.claude', 'Claude'),
  ('com.twitter.android', 'X'),
];
