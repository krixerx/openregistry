package com.openregistry.backend.forms;

/** A registry call that gave no row, with the reason. */
public class RegistryException extends RuntimeException {

  public enum Kind {
    NOT_FOUND,
    SUBMITTED,
    /** The engine has already read the submission, so it can no longer change. */
    CONSUMED,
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
