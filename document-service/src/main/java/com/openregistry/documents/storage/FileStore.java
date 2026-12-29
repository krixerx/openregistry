package com.openregistry.documents.storage;

import java.time.Duration;
import java.util.Map;

/** The files behind the document records. */
public interface FileStore {

  void put(String key, String contentType, byte[] content);

  /** False when there is no file under {@code from}. */
  boolean copy(String from, String to);

  void delete(String key);

  /** Storage accepts only this type and size under the link. */
  Link uploadLink(String key, String contentType, long size);

  Link downloadLink(String key, String filename);

  /** A signed address, and the headers its caller must send. */
  record Link(String url, Map<String, String> headers, Duration validFor) {}
}
