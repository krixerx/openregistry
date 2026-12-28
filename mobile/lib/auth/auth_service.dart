import 'dart:convert';
import 'dart:math';

import 'package:crypto/crypto.dart';
import 'package:flutter/foundation.dart';
import 'package:http/http.dart' as http;
import 'package:web/web.dart' as web;

import 'auth_config.dart';

/// Signs in with OpenID Connect and PKCE as the `openregistry-mobile` client.
/// The tokens are in `sessionStorage`, so a reload keeps the session.
class AuthService extends ChangeNotifier {
  AuthService({http.Client? client}) : _client = client ?? http.Client();

  final http.Client _client;

  static const _kVerifier = 'openregistry_pkce_verifier';
  static const _kState = 'openregistry_oauth_state';
  static const _kRefresh = 'openregistry_refresh_token';

  String? _accessToken;
  String? _refreshToken;
  DateTime? _expiresAt;
  String? _username;
  String? _userId;

  bool get isAuthenticated => _accessToken != null;

  /// The token's `name`, else the login name.
  String? get username => _username;

  /// The login name, else `sub`. The engine knows the starter of a case by it.
  String? get userId => _userId;

  /// The address of the app without query and fragment, for example
  /// `http://localhost:3001/mobile/`.
  String get _redirectUri {
    final loc = web.window.location;
    return '${loc.origin}${loc.pathname}';
  }

  /// Finishes a login that has just returned, or restores a saved session.
  Future<void> init() async {
    final params = Uri.parse(web.window.location.href).queryParameters;
    if (params['code'] != null && params['state'] != null) {
      await _completeLogin(params['code']!, params['state']!);
      _stripQueryFromUrl();
      return;
    }
    final saved = web.window.sessionStorage.getItem(_kRefresh);
    if (saved != null && saved.isNotEmpty) {
      _refreshToken = saved;
      try {
        await _refresh();
      } catch (_) {
        _clear();
      }
    }
  }

  Future<void> login() async {
    final verifier = _randomString(64);
    final state = _randomString(24);
    web.window.sessionStorage.setItem(_kVerifier, verifier);
    web.window.sessionStorage.setItem(_kState, state);

    final url = Uri.parse(AuthConfig.authorizationEndpoint).replace(
      queryParameters: {
        'client_id': AuthConfig.clientId,
        'response_type': 'code',
        // The client has no 'profile' scope, and Keycloak refuses to be asked
        // for it.
        'scope': 'openid',
        'redirect_uri': _redirectUri,
        'state': state,
        'code_challenge': _codeChallenge(verifier),
        'code_challenge_method': 'S256',
      },
    );
    web.window.location.href = url.toString();
  }

  Future<void> logout() async {
    final refresh = _refreshToken;
    _clear();
    notifyListeners();
    final url = Uri.parse(AuthConfig.endSessionEndpoint).replace(
      queryParameters: {
        'client_id': AuthConfig.clientId,
        'post_logout_redirect_uri': _redirectUri,
        if (refresh != null) 'refresh_token': refresh,
      },
    );
    web.window.location.href = url.toString();
  }

  /// Renewed when it ends within 30 seconds; null when signed out.
  Future<String?> token() async {
    if (_accessToken == null) return null;
    final exp = _expiresAt;
    if (exp != null && exp.difference(DateTime.now()).inSeconds < 30) {
      try {
        await _refresh();
      } catch (_) {
        _clear();
        notifyListeners();
        return null;
      }
    }
    return _accessToken;
  }

  Future<void> _completeLogin(String code, String state) async {
    final expectedState = web.window.sessionStorage.getItem(_kState);
    final verifier = web.window.sessionStorage.getItem(_kVerifier);
    web.window.sessionStorage.removeItem(_kState);
    web.window.sessionStorage.removeItem(_kVerifier);
    if (expectedState == null || state != expectedState || verifier == null) {
      throw StateError('OAuth state/verifier mismatch');
    }
    await _exchange({
      'grant_type': 'authorization_code',
      'client_id': AuthConfig.clientId,
      'code': code,
      'redirect_uri': _redirectUri,
      'code_verifier': verifier,
    });
  }

  Future<void> _refresh() async {
    final refresh = _refreshToken;
    if (refresh == null) throw StateError('No refresh token');
    await _exchange({
      'grant_type': 'refresh_token',
      'client_id': AuthConfig.clientId,
      'refresh_token': refresh,
    });
  }

  Future<void> _exchange(Map<String, String> body) async {
    final res = await _client.post(
      Uri.parse(AuthConfig.tokenEndpoint),
      headers: {'Content-Type': 'application/x-www-form-urlencoded'},
      body: body,
    );
    if (res.statusCode != 200) {
      throw Exception('Token endpoint HTTP ${res.statusCode}');
    }
    final json = jsonDecode(res.body) as Map<String, dynamic>;
    _accessToken = json['access_token'] as String?;
    _refreshToken = (json['refresh_token'] as String?) ?? _refreshToken;
    final expiresIn = (json['expires_in'] as num?)?.toInt() ?? 60;
    _expiresAt = DateTime.now().add(Duration(seconds: expiresIn));
    final claims = _claimsFromJwt(_accessToken);
    _username = (claims?['name'] ?? claims?['preferred_username']) as String?;
    _userId = (claims?['preferred_username'] ?? claims?['sub']) as String?;
    if (_refreshToken != null) {
      web.window.sessionStorage.setItem(_kRefresh, _refreshToken!);
    }
    notifyListeners();
  }

  void _clear() {
    _accessToken = null;
    _refreshToken = null;
    _expiresAt = null;
    _username = null;
    _userId = null;
    web.window.sessionStorage.removeItem(_kRefresh);
  }

  void _stripQueryFromUrl() {
    final loc = web.window.location;
    web.window.history
        .replaceState(null, '', '${loc.origin}${loc.pathname}');
  }

  /// Not verified, so only for showing; the server checks the token on every
  /// call.
  static Map<String, dynamic>? _claimsFromJwt(String? jwt) {
    if (jwt == null) return null;
    final parts = jwt.split('.');
    if (parts.length != 3) return null;
    try {
      return jsonDecode(
        utf8.decode(base64Url.decode(base64Url.normalize(parts[1]))),
      ) as Map<String, dynamic>;
    } catch (_) {
      return null;
    }
  }

  static String _randomString(int len) {
    const chars =
        'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~';
    final r = Random.secure();
    return List.generate(len, (_) => chars[r.nextInt(chars.length)]).join();
  }

  static String _codeChallenge(String verifier) {
    final digest = sha256.convert(ascii.encode(verifier));
    return base64Url.encode(digest.bytes).replaceAll('=', '');
  }
}
