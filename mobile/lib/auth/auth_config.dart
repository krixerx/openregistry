/// Keycloak settings from `window.__ENV__`, which docker/40-runtime-env.sh
/// writes when the container starts. `dart:js_interop` works only on the web.
library;

import 'dart:js_interop';

extension type _Env(JSObject _) implements JSObject {
  external String? get KEYCLOAK_URL;
  external String? get KEYCLOAK_REALM;
  external String? get KEYCLOAK_CLIENT_ID;
}

@JS('window.__ENV__')
external _Env? get _env;

String _orDefault(String? v, String fallback) =>
    (v != null && v.isNotEmpty) ? v : fallback;

class AuthConfig {
  /// As the browser reaches it, not the name inside Docker.
  static String get keycloakUrl =>
      _orDefault(_env?.KEYCLOAK_URL, 'http://localhost:8180');

  static String get realm => _orDefault(_env?.KEYCLOAK_REALM, 'openregistry');

  static String get clientId =>
      _orDefault(_env?.KEYCLOAK_CLIENT_ID, 'openregistry-mobile');

  static String get issuer => '$keycloakUrl/realms/$realm';
  static String get authorizationEndpoint =>
      '$issuer/protocol/openid-connect/auth';
  static String get tokenEndpoint => '$issuer/protocol/openid-connect/token';
  static String get endSessionEndpoint =>
      '$issuer/protocol/openid-connect/logout';
}
