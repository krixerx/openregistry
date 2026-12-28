import 'dart:convert';

import 'package:http/http.dart' as http;

import 'config.dart';
import 'documents.dart';

/// What the app calls a service.
class ServiceDefinition {
  ServiceDefinition({
    required this.id,
    required this.key,
    required this.name,
    required this.version,
  });

  /// With its version, like `vehicle:3:abc…`; a case names it.
  final String id;
  final String key;
  final String name;
  final int version;

  factory ServiceDefinition.fromJson(Map<String, dynamic> json) =>
      ServiceDefinition(
        id: json['id'] as String,
        key: json['key'] as String,
        name: (json['name'] as String?) ?? json['key'] as String,
        version: json['version'] as int,
      );
}

/// Coarser than in the portal, which also shows whose turn it is.
enum ApplicationStatus { inProgress, approved, ended }

/// A case from `GET /api/cases`, with only what the list needs.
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

  /// Null while the case is open.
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

/// A case with the name of its service.
class Application {
  Application({
    required this.instance,
    required this.serviceName,
    required this.hasCertificate,
  });

  final ProcessInstance instance;
  final String serviceName;

  /// A case with a certificate counts as approved.
  final bool hasCertificate;

  ApplicationStatus get status {
    if (!instance.isEnded) return ApplicationStatus.inProgress;
    return hasCertificate
        ? ApplicationStatus.approved
        : ApplicationStatus.ended;
  }
}

/// Client for the backend's `/api`. Only the list of services works without
/// signing in.
class EngineClient {
  EngineClient({http.Client? client, this.tokenProvider})
      : _client = client ?? http.Client();

  final http.Client _client;

  late final DocumentsClient _documents =
      DocumentsClient(client: _client, tokenProvider: tokenProvider);

  /// Null when signed out.
  final Future<String?> Function()? tokenProvider;

  Future<Map<String, String>> _headers() async {
    final headers = {'Accept': 'application/json'};
    final token = await tokenProvider?.call();
    if (token != null) headers['Authorization'] = 'Bearer $token';
    return headers;
  }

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

  /// The user's own cases, newest first.
  Future<List<Application>> listMyApplications() async {
    final results = await Future.wait([
      _listMyInstances(),
      listServices(),
    ]);
    final instances = results[0] as List<ProcessInstance>;
    final defs = results[1] as List<ServiceDefinition>;

    // The list has only the latest versions, so an older case is named by its
    // key.
    final nameById = {for (final d in defs) d.id: d.name};
    final nameByKey = {for (final d in defs) d.key: d.name};
    String nameFor(ProcessInstance pi) =>
        nameById[pi.processDefinitionId] ??
        nameByKey[pi.processDefinitionKey] ??
        pi.processDefinitionKey;

    // A failure counts as no certificate, so it never fails the list.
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
