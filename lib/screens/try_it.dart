import 'package:material_ui/material_ui.dart';

/// A sample chat layout to try the bubble on. The bubble never reads these messages.
class TryItScreen extends StatelessWidget {
  const TryItScreen({super.key});

  static const _messages = <(bool, String)>[
    (false, 'Hi Vishwa, are we still on for the GST review tomorrow?'),
    (true, 'Yes, I have the reconciliation ready.'),
    (false, 'Great. Can we move it to 4 pm instead of 11? I have a bank visit in the morning.'),
  ];

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Scaffold(
      appBar: AppBar(title: const Text('Ramesh (sample chat)')),
      body: Column(
        children: [
          Expanded(
            child: ListView(
              padding: const EdgeInsets.all(12),
              children: [
                for (final (mine, text) in _messages)
                  Align(
                    alignment: mine ? Alignment.centerRight : Alignment.centerLeft,
                    child: Container(
                      margin: EdgeInsets.only(
                        top: 6,
                        bottom: 6,
                        left: mine ? 80 : 0,
                        right: mine ? 0 : 80,
                      ),
                      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
                      decoration: BoxDecoration(
                        color: mine ? scheme.primaryContainer : scheme.surfaceContainerHighest,
                        borderRadius: BorderRadius.circular(12),
                      ),
                      child: Text(text),
                    ),
                  ),
                const SizedBox(height: 16),
                Text(
                  'Type a few words in the box below, like "can we move it to 4", '
                  'then tap the ✦ bubble and Rewrite. Or tap Speak. Drag the '
                  'bubble anywhere; it stays there.',
                  style: Theme.of(context).textTheme.bodySmall,
                  textAlign: TextAlign.center,
                ),
              ],
            ),
          ),
          SafeArea(
            child: Padding(
              padding: const EdgeInsets.all(8),
              child: TextField(
                minLines: 1,
                maxLines: 4,
                decoration: InputDecoration(
                  hintText: 'Message',
                  filled: true,
                  border: OutlineInputBorder(
                    borderRadius: BorderRadius.circular(24),
                    borderSide: BorderSide.none,
                  ),
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }
}
