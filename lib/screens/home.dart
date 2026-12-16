import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../native.dart';
import 'apps.dart';
import 'disclosure.dart';
import 'settings.dart';
import 'try_it.dart';

class HomeScreen extends StatefulWidget {
  const HomeScreen({super.key});

  @override
  State<HomeScreen> createState() => _HomeScreenState();
}

class _HomeScreenState extends State<HomeScreen> with WidgetsBindingObserver {
  FlowStatus _status = FlowStatus.empty;
  FlowSettings? _settings;
  bool _loading = true;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _refresh();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    // Coming back from Android settings: pick up the new state.
    if (state == AppLifecycleState.resumed) _refresh();
  }

  Future<void> _refresh() async {
    try {
      final status = await Native.status();
      final settings = await Native.settings();
      if (!mounted) return;
      setState(() {
        _status = status;
        _settings = settings;
        _loading = false;
      });
    } on PlatformException catch (e) {
      if (!mounted) return;
      setState(() => _loading = false);
      _snack(e.message ?? 'Could not read the setup state.');
    }
  }

  void _snack(String msg) => ScaffoldMessenger.of(context)
      .showSnackBar(SnackBar(content: Text(msg)));

  Future<void> _open(Widget screen) async {
    await Navigator.of(context)
        .push(MaterialPageRoute<void>(builder: (_) => screen));
    await _refresh();
  }

  Future<void> _requestMic() async {
    final ok = await Native.requestMic();
    if (!ok && mounted) {
      _snack('Microphone not allowed. You can allow it in App info → Permissions.');
    }
    await _refresh();
  }

  @override
  Widget build(BuildContext context) {
    final s = _status;
    final theme = Theme.of(context);
    return Scaffold(
      appBar: AppBar(title: const Text('Personal Flow')),
      body: _loading
          ? const Center(child: CircularProgressIndicator())
          : RefreshIndicator(
              onRefresh: _refresh,
              child: ListView(
                padding: const EdgeInsets.all(16),
                children: [
                  _StatusCard(status: s, enabled: _settings?.enabled ?? true),
                  const SizedBox(height: 16),
                  Text('Setup', style: theme.textTheme.titleMedium),
                  const SizedBox(height: 4),
                  _Step(
                    number: 1,
                    done: s.consent,
                    title: 'Read what Personal Flow reads',
                    subtitle: 'What is read, when, and what is sent to Google.',
                    onTap: () => _open(const DisclosureScreen()),
                  ),
                  _Step(
                    number: 2,
                    done: s.hasKey,
                    title: 'Add your Gemini API key',
                    subtitle: 'Free to start. Stored encrypted on this phone.',
                    onTap: () => _open(const SettingsScreen(focusKey: true)),
                  ),
                  _Step(
                    number: 3,
                    done: s.serviceOn,
                    enabled: s.consent,
                    title: 'Turn on Personal Flow in Accessibility',
                    subtitle: s.consent
                        ? 'Settings → Accessibility → Personal Flow → On. '
                            'If the switch is greyed out, see below.'
                        : 'Do step 1 first.',
                    onTap: Native.openAccessibilitySettings,
                  ),
                  if (s.consent && !s.serviceOn) const _RestrictedHelp(),
                  _Step(
                    number: 4,
                    done: s.mic,
                    title: 'Allow the microphone',
                    subtitle: 'Only for voice typing, only while you speak.',
                    onTap: _requestMic,
                  ),
                  const SizedBox(height: 16),
                  Text('Use it', style: theme.textTheme.titleMedium),
                  Card(
                    child: Column(
                      children: [
                        SwitchListTile(
                          title: const Text('Show the bubble'),
                          subtitle:
                              const Text('Turn off to pause Personal Flow everywhere.'),
                          value: _settings?.enabled ?? true,
                          onChanged: (v) async {
                            final saved = await Native.save({'enabled': v});
                            setState(() => _settings = saved);
                          },
                        ),
                        ListTile(
                          leading: const Icon(Icons.chat_bubble_outline),
                          title: const Text('Try it here'),
                          subtitle: const Text('A sample chat to test the bubble.'),
                          onTap: () => _open(const TryItScreen()),
                        ),
                        ListTile(
                          leading: const Icon(Icons.tune),
                          title: const Text('Tone, language and key'),
                          onTap: () => _open(const SettingsScreen()),
                        ),
                        ListTile(
                          leading: const Icon(Icons.apps),
                          title: const Text('Apps'),
                          subtitle: Text(
                            switch (_settings) {
                              null => '',
                              final st when st.allApps => st.hidden.isEmpty
                                  ? 'Every app with a text box'
                                  : 'Every app except ${st.hidden.length} hidden',
                              final st => '${st.apps.length} apps show the bubble',
                            },
                          ),
                          onTap: () => _open(const AppsScreen()),
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(height: 16),
                  Text(
                    'Personal Flow never reads your chats, only the text you type when you tap Rewrite, '
                    'skips password fields, and never sends a message for you. '
                    'You always press Send yourself.',
                    style: theme.textTheme.bodySmall,
                  ),
                  const SizedBox(height: 8),
                  Text(
                    'Turned off Play Protect to install this? Turn "Scan apps with '
                    'Play Protect" back on in the Play Store now. For the next update, '
                    'uninstall this version first, then install the new APK.',
                    style: theme.textTheme.bodySmall,
                  ),
                ],
              ),
            ),
    );
  }
}

class _StatusCard extends StatelessWidget {
  const _StatusCard({required this.status, required this.enabled});

  final FlowStatus status;
  final bool enabled;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final left = status.stepsLeft;
    final ready = left == 0 || (left == 1 && !status.mic);
    final String title;
    final String body;
    if (!enabled) {
      title = 'Paused';
      body = 'The bubble is off. Turn on "Show the bubble" below.';
    } else if (ready) {
      title = 'Ready';
      body = status.mic
          ? 'Open a chat and tap the text box. The ✦ bubble appears next to it.'
          : 'Rewrite works. Allow the microphone to use voice typing too.';
    } else {
      title = left == 1 ? '1 step left' : '$left steps left';
      body = 'Finish setup below and the bubble will show in your chat apps.';
    }
    return Card(
      color: ready && enabled ? scheme.primaryContainer : scheme.surfaceContainerHighest,
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(title, style: Theme.of(context).textTheme.headlineSmall),
            const SizedBox(height: 4),
            Text(body),
          ],
        ),
      ),
    );
  }
}

class _Step extends StatelessWidget {
  const _Step({
    required this.number,
    required this.done,
    required this.title,
    required this.subtitle,
    required this.onTap,
    this.enabled = true,
  });

  final int number;
  final bool done;
  final bool enabled;
  final String title;
  final String subtitle;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Card(
      child: ListTile(
        enabled: enabled,
        leading: CircleAvatar(
          backgroundColor: done ? scheme.primary : scheme.surfaceContainerHighest,
          foregroundColor: done ? scheme.onPrimary : scheme.onSurface,
          child: done ? const Icon(Icons.check) : Text('$number'),
        ),
        title: Text(title),
        subtitle: Text(subtitle),
        trailing: const Icon(Icons.chevron_right),
        onTap: enabled ? onTap : null,
      ),
    );
  }
}

/// Android 13+ blocks accessibility for apps installed from an APK until the
/// user allows "restricted settings" in App info.
class _RestrictedHelp extends StatelessWidget {
  const _RestrictedHelp();

  @override
  Widget build(BuildContext context) {
    return Card(
      color: Theme.of(context).colorScheme.tertiaryContainer,
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text(
              'Switch greyed out or "Restricted setting"?',
              style: TextStyle(fontWeight: FontWeight.bold),
            ),
            const SizedBox(height: 6),
            const Text(
              'Android blocks this for apps installed from an APK. Open App info, '
              'tap ⋮ (top right) → "Allow restricted settings", confirm, then come '
              'back and do step 3 again. On some phones the option only appears '
              'after you have tried step 3 once.',
            ),
            const SizedBox(height: 8),
            FilledButton.tonal(
              onPressed: Native.openAppInfo,
              child: const Text('Open App info'),
            ),
          ],
        ),
      ),
    );
  }
}
