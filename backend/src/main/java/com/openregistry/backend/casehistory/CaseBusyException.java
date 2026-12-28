package com.openregistry.backend.casehistory;

/** Too many cases are locked at once; the caller may try again shortly. */
public class CaseBusyException extends RuntimeException {

  public CaseBusyException() {
    super("too many cases are locked");
  }
}
