/// Where the backend is. On the web it has the same origin as the app; a native
/// build names the host with
/// `--dart-define=ENGINE_BASE=https://app.example.com`.
library;

const String _engineBaseOverride =
    String.fromEnvironment('ENGINE_BASE', defaultValue: '');

Uri get engineBase {
  if (_engineBaseOverride.isNotEmpty) return Uri.parse(_engineBaseOverride);
  return Uri.parse(Uri.base.origin);
}
