import 'package:flutter/material.dart';
import 'package:permission_handler/permission_handler.dart';

import 'app_controller.dart';
import 'ui/home_screen.dart';

final controller = AppController();

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  await controller.init();
  // If permissions were granted before (e.g. the app was restarted in the
  // background), reconnect to the stick right away without any screen.
  if (await Permission.bluetoothConnect.isGranted && await Permission.bluetoothScan.isGranted) {
    controller.startLink();
  }
  runApp(const IdeaStickApp());
}

class IdeaStickApp extends StatelessWidget {
  const IdeaStickApp({super.key});

  @override
  Widget build(BuildContext context) {
    final scheme = ColorScheme.fromSeed(seedColor: const Color(0xFF3D7BFF));
    return MaterialApp(
      title: 'Idea Stick',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(colorScheme: scheme, useMaterial3: true),
      darkTheme: ThemeData(
        colorScheme: ColorScheme.fromSeed(seedColor: const Color(0xFF3D7BFF), brightness: Brightness.dark),
        useMaterial3: true,
      ),
      home: HomeScreen(controller: controller),
    );
  }
}
