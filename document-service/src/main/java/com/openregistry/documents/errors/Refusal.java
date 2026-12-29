package com.openregistry.documents.errors;

import org.springframework.http.HttpStatus;

/**
 * A request the service does not accept. The message goes to the caller and the log, so it never
 * holds a value from the request.
 */
public class Refusal extends RuntimeException {

  private final HttpStatus status;
  private final String code;

  public Refusal(HttpStatus status, String code, String message) {
    super(message);
    this.status = status;
    this.code = code;
  }

  public static Refusal badRequest(String message) {
    return new Refusal(HttpStatus.BAD_REQUEST, "bad_request", message);
  }

  public static Refusal notFound() {
    return new Refusal(HttpStatus.NOT_FOUND, "not_found", "No such document.");
  }

  public HttpStatus status() {
    return status;
  }

  public String code() {
    return code;
  }
}
