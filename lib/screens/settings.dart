import 'package:material_ui/material_ui.dart';

import '../native.dart';

class SettingsScreen extends StatefulWidget {
  const SettingsScreen({super.key, this.focusKey = false});

  /// Opens with the key box focused (from setup step 2).
  final bool focusKey;

  @override
  State<SettingsScreen> createState() => _SettingsScreenState();
}

class _SettingsScreenState extends State<SettingsScreen> {
  FlowSettings? _s;
  bool _hasKey = false;
  final _key = TextEditingController();
  final _model = TextEditingController();
  bool _busy = false;
  String? _keyMessage;

  @override
  void initState() {
    super.initState();
    _load();
  }

  @override
  void dispose() {
    _key.dispose();
    _model.dispose();
    super.dispose();
  }

  Future<void> _load() async {
    final s = await Native.settings();
    final st = await Native.status();
    if (!mounted) return;
    setState(() {
      _s = s;
      _hasKey = st.hasKey;
      _model.text = s.customModel;
    });
  }

  Future<void> _save(Map<String, Object?> v) async {
    final s = await Native.save(v);
    if (mounted) setState(() => _s = s);
  }

  Future<void> _saveKey() async {
    final key = _key.text.trim();
    if (key.isEmpty) return;
    setState(() {
      _busy = true;
      _keyMessage = 'Checking the key with Gemini…';
    });
    final typedModel = _model.text.trim();
    if (typedModel.isNotEmpty && typedModel != _s?.customModel) {
      await _save({'model': typedModel});
    }
    final result = await Native.testKey(key);
    final ok = result == 'ok' || result.startsWith('ok:');
    if (ok) {
      await Native.setApiKey(key);
      _key.clear();
    }
    if (!mounted) return;
    if (result.startsWith('ok:')) await _load();
    if (!mounted) return;
    setState(() {
      _busy = false;
      _hasKey = _hasKey || ok;
      _keyMessage = !ok
          ? result
          : result == 'ok'
              ? 'Key saved. It works.'
              : 'Key saved. It works with ${result.substring(3)}, so I '
                  'switched the model to that.';
    });
  }

  Future<void> _removeKey() async {
    await Native.setApiKey(null);
    if (mounted) {
      setState(() {
        _hasKey = false;
        _keyMessage = 'Key removed from this phone.';
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final s = _s;
    final t = Theme.of(context).textTheme;
    return Scaffold(
      appBar: AppBar(title: const Text('Tone, language and key')),
      body: s == null
          ? const Center(child: CircularProgressIndicator())
          : ListView(
              padding: const EdgeInsets.all(16),
              children: [
                Text('Default tone', style: t.titleMedium),
                const SizedBox(height: 8),
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: [
                    for (final (id, label) in tones)
                      ChoiceChip(
                        label: Text(label),
                        selected: s.tone == id,
                        onSelected: (_) => _save({'tone': id}),
                      ),
                  ],
                ),
                const SizedBox(height: 4),
                Text('You can switch tone in the bubble too; it remembers your last pick.',
                    style: t.bodySmall),
                const SizedBox(height: 20),
                Text('Reply mode writes in', style: t.titleMedium),
                Text('It still understands Kannada, Konkani and Hindi chats.', style: t.bodySmall),
                RadioGroup<String>(
                  groupValue: s.replyLang,
                  onChanged: (v) => _save({'replyLang': v}),
                  child: const Column(
                    children: [
                      RadioListTile(value: 'english', title: Text('English')),
                      RadioListTile(value: 'match', title: Text('Match the chat')),
                      RadioListTile(value: 'hinglish', title: Text('Hinglish')),
                    ],
                  ),
                ),
                const SizedBox(height: 12),
                Text('Voice typing writes in', style: t.titleMedium),
                Text('Speak Kannada, Konkani, Hindi, English or a mix.', style: t.bodySmall),
                RadioGroup<String>(
                  groupValue: s.voiceLang,
                  onChanged: (v) => _save({'voiceLang': v}),
                  child: const Column(
                    children: [
                      RadioListTile(value: 'english', title: Text('English')),
                      RadioListTile(value: 'hinglish', title: Text('Hinglish')),
                      RadioListTile(value: 'same', title: Text('The language I spoke')),
                    ],
                  ),
                ),
                const Divider(height: 32),
                Text('Gemini API key', style: t.titleMedium),
                const SizedBox(height: 4),
                Text(
                  _hasKey
                      ? 'A key is saved on this phone (encrypted). Paste a new one to replace it.'
                      : 'Personal Flow uses your own Google Gemini key. Get one free from Google AI Studio, then paste it here.',
                  style: t.bodySmall,
                ),
                const SizedBox(height: 8),
                TextField(
                  controller: _key,
                  autofocus: widget.focusKey && !_hasKey,
                  obscureText: true,
                  autocorrect: false,
                  enableSuggestions: false,
                  decoration: const InputDecoration(
                    border: OutlineInputBorder(),
                    labelText: 'Paste API key',
                  ),
                ),
                const SizedBox(height: 8),
                Row(
                  children: [
                    FilledButton(
                      onPressed: _busy ? null : _saveKey,
                      child: const Text('Check and save'),
                    ),
                    const SizedBox(width: 8),
                    TextButton(
                      onPressed: () =>
                          Native.openUrl('https://aistudio.google.com/apikey'),
                      child: const Text('Get a free key'),
                    ),
                    const Spacer(),
                    if (_hasKey)
                      TextButton(onPressed: _removeKey, child: const Text('Remove')),
                  ],
                ),
                if (_keyMessage != null)
                  Padding(
                    padding: const EdgeInsets.only(top: 4),
                    child: SelectableText(_keyMessage!),
                  ),
                const SizedBox(height: 8),
                Text(
                  'On the free tier Google may use what you send to improve its '
                  'products. Turning on billing for the key stops that; normal use '
                  'costs a few rupees a month.',
                  style: t.bodySmall,
                ),
                const Divider(height: 32),
                Text('Quality', style: t.titleMedium),
                const SizedBox(height: 8),
                SegmentedButton<String>(
                  segments: const [
                    ButtonSegment(value: 'fast', label: Text('Fast')),
                    ButtonSegment(value: 'balanced', label: Text('Balanced')),
                    ButtonSegment(value: 'best', label: Text('Best')),
                  ],
                  selected: {s.quality},
                  onSelectionChanged: (v) {
                    _model.clear();
                    _save({'quality': v.first});
                  },
                ),
                const SizedBox(height: 6),
                Text(
                  switch (s.quality) {
                    'fast' => 'Gemini Flash-Lite: quickest and cheapest, simpler replies.',
                    'best' => 'Gemini Pro: best writing, a little slower. Needs billing '
                        'turned on for your key; the free tier refuses it.',
                    _ => 'Gemini Flash: good replies at low cost. Recommended.',
                  },
                  style: t.bodySmall,
                ),
                Text('Using: ${s.model}', style: t.bodySmall),
                const SizedBox(height: 12),
                TextField(
                  controller: _model,
                  decoration: const InputDecoration(
                    border: OutlineInputBorder(),
                    labelText: 'Custom model (optional)',
                    helperText: 'Leave empty to follow the Quality setting.',
                  ),
                  onSubmitted: (v) => _save({'model': v}),
                ),
                Align(
                  alignment: Alignment.centerRight,
                  child: TextButton(
                    onPressed: () {
                      _model.clear();
                      _save({'quality': s.quality});
                    },
                    child: const Text('Clear'),
                  ),
                ),
                const SizedBox(height: 20),
                Text('Bubble position', style: t.titleMedium),
                Text(
                  s.bubbleMoved
                      ? 'The bubble stays where you dragged it.'
                      : 'Drag the bubble anywhere; it stays there.',
                  style: t.bodySmall,
                ),
                if (s.bubbleMoved)
                  Align(
                    alignment: Alignment.centerLeft,
                    child: TextButton(
                      onPressed: () => _save({'resetBubble': true}),
                      child: const Text('Put it back next to the text box'),
                    ),
                  ),
              ],
            ),
    );
  }
}
