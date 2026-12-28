import 'dart:convert';

import 'package:http/http.dart' as http;

import 'config.dart';
import 'pack.dart';

/// A document of a case, with only what the app needs.
class DocumentEntry {
  DocumentEntry({
    required this.id,
    required this.category,
    required this.filename,
    required this.contentType,
    required this.createdAt,
  });

  final String id;

  /// For example `generated-certificate`; a user uploads no `generated-` one.
  final String category;
  final String filename;
  final String contentType;
  final DateTime? createdAt;

  /// What the wallet holds.
  bool get isCertificate => category == 'generated-certificate';

  /// Made by the system, not uploaded.
  bool get isGenerated => category.startsWith('generated-');

  String get label => Pack.current.documentLabel(category);

  factory DocumentEntry.fromJson(Map<String, dynamic> json) => DocumentEntry(
        id: json['id'] as String,
        category: json['category'] as String,
        filename: json['filename'] as String,
        contentType: json['contentType'] as String,
        createdAt: (json['createdAt'] as String?) != null
            ? DateTime.tryParse(json['createdAt'] as String)
            : null,
      );
}

/// Client for `/api/documents`. The backend checks who may see a case.
class DocumentsClient {
  DocumentsClient({http.Client? client, this.tokenProvider})
      : _client = client ?? http.Client();

  final http.Client _client;
  final Future<String?> Function()? tokenProvider;

  Future<Map<String, String>> _headers() async {
    final headers = {'Accept': 'application/json'};
    final token = await tokenProvider?.call();
    if (token != null) headers['Authorization'] = 'Bearer $token';
    return headers;
  }

  /// In the order they were made.
  Future<List<DocumentEntry>> listAttachments(String processInstanceId) async {
    final uri = engineBase.replace(
      path: '/api/documents/${Uri.encodeComponent(processInstanceId)}',
    );
    // A new certificate must not hide behind a cached list.
    final res = await _client.get(
      uri,
      headers: {...await _headers(), 'Cache-Control': 'no-store'},
    );
    if (res.statusCode != 200) {
      throw Exception('Documents API returned HTTP ${res.statusCode}');
    }
    final list = jsonDecode(res.body) as List<dynamic>;
    return list
        .map((e) => DocumentEntry.fromJson(e as Map<String, dynamic>))
        .toList();
  }

  /// Works for about a minute.
  Future<String> getDownloadUrl(String attachmentId) async {
    final uri = engineBase.replace(
      path: '/api/documents/attachments/${Uri.encodeComponent(attachmentId)}'
          '/download-url',
    );
    final res = await _client.get(uri, headers: await _headers());
    if (res.statusCode != 200) {
      throw Exception('Download URL returned HTTP ${res.statusCode}');
    }
    final json = jsonDecode(res.body) as Map<String, dynamic>;
    return json['url'] as String;
  }
}
