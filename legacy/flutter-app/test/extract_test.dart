// Times the one-time model unpack (pure Dart bzip2) the phone does after download.
import 'dart:io';
import 'package:archive/archive_io.dart';
import 'package:flutter_test/flutter_test.dart';

const archive = String.fromEnvironment('ARCHIVE');

void main() {
  test('unpack model archive', () async {
    final out = '${Directory.systemTemp.path}/unpack_test';
    final sw = Stopwatch()..start();
    await extractFileToDisk(archive, out);
    print('UNPACK ${sw.elapsed.inSeconds} s');
    expect(Directory(out).listSync(recursive: true).whereType<File>().length, greaterThan(3));
  }, skip: archive.isEmpty, timeout: const Timeout(Duration(minutes: 30)));
}
