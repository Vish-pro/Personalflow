import 'package:material_ui/material_ui.dart';

import 'screens/home.dart';

void main() {
  runApp(const PersonalFlowApp());
}

class PersonalFlowApp extends StatelessWidget {
  const PersonalFlowApp({super.key});

  static const _seed = Color(0xFF7B6CFF);

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'Personal Flow',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(
        colorScheme: ColorScheme.fromSeed(seedColor: _seed),
        useMaterial3: true,
      ),
      darkTheme: ThemeData(
        colorScheme:
            ColorScheme.fromSeed(seedColor: _seed, brightness: Brightness.dark),
        useMaterial3: true,
      ),
      home: const HomeScreen(),
    );
  }
}
