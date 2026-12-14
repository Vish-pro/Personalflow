import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:personalflow/main.dart';
import 'package:personalflow/native.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  setUp(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(const MethodChannel('personalflow/native'), (call) async {
      switch (call.method) {
        case 'status':
          return {'serviceOn': false, 'mic': false, 'hasKey': false, 'consent': false};
        case 'getSettings':
          return {'enabled': true, 'tone': 'casual', 'apps': ['com.whatsapp']};
      }
      return null;
    });
  });

  testWidgets('home shows the four setup steps', (tester) async {
    await tester.pumpWidget(const PersonalFlowApp());
    await tester.pumpAndSettle();
    expect(find.text('Personal Flow'), findsOneWidget);
    expect(find.text('4 steps left'), findsOneWidget);
    expect(find.text('Add your Gemini API key'), findsOneWidget);
  });

  test('status counts steps left', () {
    final s = FlowStatus.fromMap({'consent': true, 'hasKey': true});
    expect(s.stepsLeft, 2);
  });

  test('settings fall back to defaults', () {
    final s = FlowSettings.fromMap(const {});
    expect(s.model, FlowSettings.defaultModel);
    expect(s.enabled, isTrue);
    expect(s.apps, isEmpty);
  });
}
