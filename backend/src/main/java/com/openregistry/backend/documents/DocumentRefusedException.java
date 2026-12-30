package com.openregistry.backend.documents;

/** The document service refused the values of a request; the message says which. */
public class DocumentRefusedException extends RuntimeException {

  DocumentRefusedException(String message) {
    super(message);
  }
}
