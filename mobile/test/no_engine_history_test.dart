import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

/// The app reads cases from the backend, never the engine's history API.
void main() {
  test('no source under lib/ mentions /history/', () {
    final offenders = Directory('lib')
        .listSync(recursive: true)
        .whereType<File>()
        .where((f) => f.path.endsWith('.dart'))
        .where((f) => f.readAsStringSync().contains('/history/'))
        .map((f) => f.path)
        .toList();
    expect(offenders, isEmpty);
  });
}
