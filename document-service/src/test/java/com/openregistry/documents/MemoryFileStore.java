package com.openregistry.documents;

import com.openregistry.documents.storage.FileStore;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import software.amazon.awssdk.core.exception.SdkClientException;

/** Files in memory, so the tests need no storage. */
public class MemoryFileStore implements FileStore {

  private final Map<String, byte[]> files = new ConcurrentHashMap<>();
  private volatile boolean down;
  private volatile boolean deletesFail;

  @Override
  public void put(String key, String contentType, byte[] content) {
    failIf(down);
    files.put(key, content);
  }

  @Override
  public boolean copy(String from, String to) {
    failIf(down);
    byte[] content = files.get(from);
    if (content == null) {
      return false;
    }
    files.put(to, content);
    return true;
  }

  @Override
  public void delete(String key) {
    failIf(down || deletesFail);
    files.remove(key);
  }

  @Override
  public Link uploadLink(String key, String contentType, long size) {
    return new Link(
        "https://files.test/" + key + "?" + contentType + "," + size,
        Map.of(),
        Duration.ofMinutes(5));
  }

  @Override
  public Link downloadLink(String key, String filename) {
    return new Link("https://files.test/" + key + "?" + filename, Map.of(), Duration.ofSeconds(60));
  }

  public Set<String> keys() {
    return new TreeSet<>(files.keySet());
  }

  public byte[] content(String key) {
    return files.get(key);
  }

  /** Until the next {@link #clear}. */
  public void goDown() {
    down = true;
  }

  /** Until the next {@link #clear}. */
  public void failDeletes() {
    deletesFail = true;
  }

  private static void failIf(boolean failing) {
    if (failing) {
      throw SdkClientException.create("connection to secret-host refused");
    }
  }

  public void clear() {
    down = false;
    deletesFail = false;
    files.clear();
  }
}
