import 'dart:convert';

import 'package:http/http.dart' as http;

import 'config.dart';
import 'documents.dart';

/// A deployed process definition — surfaced to the applicant as a "service".
/// Mirrors the React SPA's `ProcessDefinition`
/// (frontend/src/api/camundaClient.ts).
class ServiceDefinition {
  ServiceDefinition({
    required this.id,
    required this.key,
    required this.name,
    required this.version,
  });

  /// The versioned definition id (e.g. `vehicle:3:abc…`). A process instance
  /// references this, so it's the join key for naming an application.
  final String id;
  final String key;
  final String name;
  final int version;

  factory ServiceDefinition.fromJson(Map<String, dynamic> json) =>
      ServiceDefinition(
        id: json['id'] as String,
        key: json['key'] as String,
        // `name` is nullable in the engine; fall back to the key like the SPA.
        name: (json['name'] as String?) ?? json['key'] as String,
        version: json['version'] as int,
      );
}

/// Status an applicant sees for one of their applications. A deliberately
/// coarser view than the SPA's `MyProcessesPage` (which inspects open tasks
/// and wait states): for mobile we only distinguish running from finished, and
/// approved from otherwise-ended.
enum ApplicationStatus { inProgress, approved, ended }

/// One of the applicant's cases, from the backend's case history
/// (`GET /api/cases`), with only the fields the mobile list needs.
class ProcessInstance {
  ProcessInstance({
    required this.id,
    required this.processDefinitionId,
    required this.processDefinitionKey,
    required this.startTime,
    required this.endTime,
  });

  final String id;
  final String processDefinitionId;
  final String processDefinitionKey;
  final DateTime startTime;

  /// Null while the instance is still running.
  final DateTime? endTime;

  bool get isEnded => endTime != null;

  factory ProcessInstance.fromCaseSummary(Map<String, dynamic> json) =>
      ProcessInstance(
        id: json['processInstanceId'] as String,
        processDefinitionId: json['processDefinitionId'] as String,
        processDefinitionKey: json['serviceKey'] as String,
        startTime: DateTime.parse(json['startedAt'] as String),
        endTime: (json['endedAt'] as String?) != null
            ? DateTime.parse(json['endedAt'] as String)
            : null,
      );
}

/// An applicant's application joined with its service name, ready for the list.
class Application {
  Application({
    required this.instance,
    required this.serviceName,
    required this.hasCertificate,
  });

  final ProcessInstance instance;
  final String serviceName;

  /// Whether the case issued a certificate — a `generated-certificate`
  /// document. This is the approval signal: the end event ids differ per
  /// service, so the issued certificate (the same credential the wallet holds)
  /// is what distinguishes an approved case from one that ended without one.
  final bool hasCertificate;

  ApplicationStatus get status {
    if (!instance.isEnded) return ApplicationStatus.inProgress;
    return hasCertificate
        ? ApplicationStatus.approved
        : ApplicationStatus.ended;
  }
}

/// Thin client for the backend's `/api` paths the applicant app reads.
///
/// Calls for the signed-in user (my applications, documents) attach the
/// Keycloak bearer token via [tokenProvider], supplied by the AuthService. The
/// services list, which the app shows before sign-in, comes from the backend's
/// anonymous `/api/public/services`.
class EngineClient {
  EngineClient({http.Client? client, this.tokenProvider})
      : _client = client ?? http.Client();

  final http.Client _client;

  /// Used to detect the issued certificate that marks an application approved.
  late final DocumentsClient _documents =
      DocumentsClient(client: _client, tokenProvider: tokenProvider);

  /// Returns a fresh access token, or null when signed out.
  final Future<String?> Function()? tokenProvider;

  Future<Map<String, String>> _headers() async {
    final headers = {'Accept': 'application/json'};
    final token = await tokenProvider?.call();
    if (token != null) headers['Authorization'] = 'Bearer $token';
    return headers;
  }

  /// The latest version of every active service; anonymous.
  Future<List<ServiceDefinition>> listServices() async {
    final uri = engineBase.replace(path: '/api/public/services');
    final res = await _client.get(uri, headers: {'Accept': 'application/json'});
    if (res.statusCode != 200) {
      throw Exception('Backend returned HTTP ${res.statusCode}');
    }
    final list = jsonDecode(res.body) as List<dynamic>;
    return list
        .map((e) => ServiceDefinition.fromJson(e as Map<String, dynamic>))
        .toList();
  }

  /// The signed-in applicant's applications, newest first, each joined with its
  /// service name. The backend scopes `/api/cases` to the token's user.
  Future<List<Application>> listMyApplications() async {
    final results = await Future.wait([
      _listMyInstances(),
      listServices(),
    ]);
    final instances = results[0] as List<ProcessInstance>;
    final defs = results[1] as List<ServiceDefinition>;

    // Name by definition id when we have it (exact version), else by key — the
    // services list is latest-version only, so older instances fall back to key.
    final nameById = {for (final d in defs) d.id: d.name};
    final nameByKey = {for (final d in defs) d.key: d.name};
    String nameFor(ProcessInstance pi) =>
        nameById[pi.processDefinitionId] ??
        nameByKey[pi.processDefinitionKey] ??
        pi.processDefinitionKey;

    // Looked up per ended instance (concurrently) and degraded to false on
    // error, so a documents hiccup never fails the list.
    final hasCert = await Future.wait(
      instances.map((pi) async {
        if (!pi.isEnded) return false;
        try {
          final docs = await _documents.listAttachments(pi.id);
          return docs.any((d) => d.isCertificate);
        } catch (_) {
          return false;
        }
      }),
    );

    return [
      for (var i = 0; i < instances.length; i++)
        Application(
          instance: instances[i],
          serviceName: nameFor(instances[i]),
          hasCertificate: hasCert[i],
        ),
    ];
  }

  Future<List<ProcessInstance>> _listMyInstances() async {
    final uri = engineBase.replace(
      path: '/api/cases',
      queryParameters: {'page': '0', 'size': '100'},
    );
    final res = await _client.get(uri, headers: await _headers());
    if (res.statusCode != 200) {
      throw Exception('Backend returned HTTP ${res.statusCode}');
    }
    final page = jsonDecode(res.body) as Map<String, dynamic>;
    return (page['items'] as List<dynamic>)
        .map((e) => ProcessInstance.fromCaseSummary(e as Map<String, dynamic>))
        .toList();
  }
}
