import 'package:material_ui/material_ui.dart';

import '../native.dart';

class AppsScreen extends StatefulWidget {
  const AppsScreen({super.key});

  @override
  State<AppsScreen> createState() => _AppsScreenState();
}

class _AppsScreenState extends State<AppsScreen> {
  List<String>? _apps;
  final _custom = TextEditingController();

  @override
  void initState() {
    super.initState();
    Native.settings().then((s) {
      if (mounted) setState(() => _apps = s.apps);
    });
  }

  @override
  void dispose() {
    _custom.dispose();
    super.dispose();
  }

  Future<void> _set(List<String> apps) async {
    final s = await Native.save({'apps': apps});
    if (mounted) setState(() => _apps = s.apps);
  }

  @override
  Widget build(BuildContext context) {
    final apps = _apps;
    final known = {for (final (id, _) in knownApps) id};
    final extra = apps?.where((a) => !known.contains(a)).toList() ?? const <String>[];
    return Scaffold(
      appBar: AppBar(title: const Text('Apps')),
      body: apps == null
          ? const Center(child: CircularProgressIndicator())
          : ListView(
              children: [
                const Padding(
                  padding: EdgeInsets.fromLTRB(16, 16, 16, 8),
                  child: Text(
                    'The bubble shows only in these apps. Keep banking and '
                    'payment apps off: Personal Flow skips them anyway.',
                  ),
                ),
                for (final (id, name) in knownApps)
                  SwitchListTile(
                    title: Text(name),
                    subtitle: Text(id),
                    value: apps.contains(id),
                    onChanged: (on) =>
                        _set(on ? [...apps, id] : apps.where((a) => a != id).toList()),
                  ),
                for (final id in extra)
                  ListTile(
                    title: Text(id),
                    trailing: IconButton(
                      icon: const Icon(Icons.delete_outline),
                      onPressed: () => _set(apps.where((a) => a != id).toList()),
                    ),
                  ),
                Padding(
                  padding: const EdgeInsets.all(16),
                  child: Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: _custom,
                          decoration: const InputDecoration(
                            labelText: 'Add another app by package name',
                            hintText: 'com.example.chat',
                          ),
                        ),
                      ),
                      IconButton(
                        icon: const Icon(Icons.add),
                        onPressed: () {
                          final id = _custom.text.trim();
                          if (id.isEmpty || apps.contains(id)) return;
                          _custom.clear();
                          _set([...apps, id]);
                        },
                      ),
                    ],
                  ),
                ),
              ],
            ),
    );
  }
}
