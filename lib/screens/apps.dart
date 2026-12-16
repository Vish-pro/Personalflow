import 'package:material_ui/material_ui.dart';

import '../native.dart';

/// A real Android package name has at least one dot, like com.reddit.frontpage.
final _packageName = RegExp(r'^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$');

String _nameOf(String id) {
  for (final (known, name) in knownApps) {
    if (known == id) return name;
  }
  return id;
}

class AppsScreen extends StatefulWidget {
  const AppsScreen({super.key});

  @override
  State<AppsScreen> createState() => _AppsScreenState();
}

class _AppsScreenState extends State<AppsScreen> {
  FlowSettings? _s;
  final _custom = TextEditingController();
  String? _error;

  @override
  void initState() {
    super.initState();
    Native.settings().then((s) {
      if (mounted) setState(() => _s = s);
    });
  }

  @override
  void dispose() {
    _custom.dispose();
    super.dispose();
  }

  Future<void> _save(Map<String, Object?> values) async {
    final s = await Native.save(values);
    if (mounted) setState(() => _s = s);
  }

  void _add(List<String> current, String key) {
    final id = _custom.text.trim();
    if (!_packageName.hasMatch(id)) {
      setState(() => _error = 'Use the full package name, like com.reddit.frontpage. '
          'You can find it in the app\'s Play Store link after "id=".');
      return;
    }
    setState(() => _error = null);
    _custom.clear();
    if (!current.contains(id)) _save({key: [...current, id]});
  }

  Widget _addRow(List<String> current, String key, String label) => Padding(
        padding: const EdgeInsets.all(16),
        child: Row(
          children: [
            Expanded(
              child: TextField(
                controller: _custom,
                decoration: InputDecoration(
                  labelText: label,
                  hintText: 'com.example.app',
                  errorText: _error,
                  errorMaxLines: 3,
                ),
              ),
            ),
            IconButton(icon: const Icon(Icons.add), onPressed: () => _add(current, key)),
          ],
        ),
      );

  @override
  Widget build(BuildContext context) {
    final s = _s;
    final t = Theme.of(context).textTheme;
    return Scaffold(
      appBar: AppBar(title: const Text('Apps')),
      body: s == null
          ? const Center(child: CircularProgressIndicator())
          : ListView(
              children: [
                SwitchListTile(
                  title: const Text('Show in every app'),
                  subtitle: const Text('Any app with a text box: Reddit, Discord, '
                      'Messages, Claude and the rest.'),
                  value: s.allApps,
                  onChanged: (on) => _save({'allApps': on}),
                ),
                const Padding(
                  padding: EdgeInsets.fromLTRB(16, 4, 16, 8),
                  child: Text('It never shows in password fields, or in banking, '
                      'UPI, wallet and password apps.'),
                ),
                const Divider(),
                if (s.allApps) ...[
                  Padding(
                    padding: const EdgeInsets.fromLTRB(16, 8, 16, 0),
                    child: Text('Hidden apps', style: t.titleMedium),
                  ),
                  Padding(
                    padding: const EdgeInsets.fromLTRB(16, 4, 16, 8),
                    child: Text(
                      s.hidden.isEmpty
                          ? 'None. Tap "Hide here" in the bubble to keep it out of an app.'
                          : 'The bubble stays out of these. Remove one to bring it back.',
                      style: t.bodySmall,
                    ),
                  ),
                  for (final id in s.hidden)
                    ListTile(
                      title: Text(_nameOf(id)),
                      subtitle: Text(id),
                      trailing: IconButton(
                        icon: const Icon(Icons.close),
                        tooltip: 'Show here again',
                        onPressed: () => _save({'hidden': s.hidden.where((a) => a != id).toList()}),
                      ),
                    ),
                  _addRow(s.hidden, 'hidden', 'Hide another app by package name'),
                ] else ...[
                  const Padding(
                    padding: EdgeInsets.fromLTRB(16, 8, 16, 8),
                    child: Text('The bubble shows only in these apps.'),
                  ),
                  for (final (id, name) in knownApps)
                    SwitchListTile(
                      title: Text(name),
                      subtitle: Text(id),
                      value: s.apps.contains(id),
                      onChanged: (on) => _save({
                        'apps': on ? [...s.apps, id] : s.apps.where((a) => a != id).toList(),
                      }),
                    ),
                  for (final id in s.apps.where((a) => !knownApps.any((k) => k.$1 == a)))
                    ListTile(
                      title: Text(id),
                      trailing: IconButton(
                        icon: const Icon(Icons.delete_outline),
                        onPressed: () => _save({'apps': s.apps.where((a) => a != id).toList()}),
                      ),
                    ),
                  _addRow(s.apps, 'apps', 'Add another app by package name'),
                ],
              ],
            ),
    );
  }
}
