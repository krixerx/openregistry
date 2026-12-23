package com.openregistry.backend.forms;

/** A domain registry call that did not answer with a row: why, and the registry's own detail. */
public class RegistryException extends RuntimeException {

  /** What the registry said, or that it could not be reached. */
  public enum Kind {
    NOT_FOUND,
    SUBMITTED,
    /** The submission was already read by the engine, so it can no longer change. */
    CONSUMED,
    /** The certificate was already withdrawn. */
    WITHDRAWN,
    INVALID,
    UNAVAILABLE
  }

  private final Kind kind;

  public RegistryException(Kind kind, String message) {
    super(message);
    this.kind = kind;
  }

  public Kind kind() {
    return kind;
  }
}
