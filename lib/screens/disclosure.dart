import 'package:material_ui/material_ui.dart';

import '../native.dart';

/// Prominent disclosure, on its own screen with its own consent button, as
/// Google Play requires for apps that use the accessibility API.
class DisclosureScreen extends StatefulWidget {
  const DisclosureScreen({super.key});

  @override
  State<DisclosureScreen> createState() => _DisclosureScreenState();
}

class _DisclosureScreenState extends State<DisclosureScreen> {
  bool? _consent;

  @override
  void initState() {
    super.initState();
    Native.status().then((s) {
      if (mounted) setState(() => _consent = s.consent);
    });
  }

  Future<void> _set(bool value) async {
    await Native.save({'consent': value});
    if (!mounted) return;
    Navigator.of(context).pop();
  }

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context).textTheme;
    return Scaffold(
      appBar: AppBar(title: const Text('What Personal Flow reads')),
      body: ListView(
        padding: const EdgeInsets.all(20),
        children: [
          Text('Personal Flow uses Android\'s Accessibility Service', style: t.titleLarge),
          const SizedBox(height: 12),
          const _Point(
            icon: Icons.visibility_outlined,
            text: 'It watches which text box you are typing in, only in the apps '
                'you choose, so it can show the ✦ bubble next to it.',
          ),
          const _Point(
            icon: Icons.touch_app_outlined,
            text: 'In Reply mode, when you tap, it reads the messages visible on '
                'screen in that one chat, plus the contact\'s name and what you '
                'have typed. Rewrite and Speak read only what you typed or said, '
                'never the chat. Nothing is read before you tap.',
          ),
          const _Point(
            icon: Icons.cloud_upload_outlined,
            text: 'It sends that text, or your voice clip when you use voice '
                'typing, to Google Gemini using your own API key, to write '
                'suggestions. Google\'s terms for your key apply.',
          ),
          const _Point(
            icon: Icons.edit_outlined,
            text: 'When you tap a suggestion, it types it into the text box. '
                'It never presses Send for you.',
          ),
          const _Point(
            icon: Icons.lock_outline,
            text: 'It never reads password, PIN or card fields, keeps no chat '
                'history, and has no server of its own. The voice clip is '
                'deleted once it is sent.',
          ),
          const SizedBox(height: 20),
          if (_consent == true)
            OutlinedButton(
              onPressed: () => _set(false),
              child: const Text('Withdraw consent and stop the bubble'),
            )
          else ...[
            FilledButton(
              onPressed: () => _set(true),
              child: const Text('I agree'),
            ),
            const SizedBox(height: 8),
            TextButton(
              onPressed: () => Navigator.of(context).pop(),
              child: const Text('Not now'),
            ),
          ],
        ],
      ),
    );
  }
}

class _Point extends StatelessWidget {
  const _Point({required this.icon, required this.text});

  final IconData icon;
  final String text;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 8),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Icon(icon, size: 22),
          const SizedBox(width: 12),
          Expanded(child: Text(text)),
        ],
      ),
    );
  }
}
