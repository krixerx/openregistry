package com.openregistry.documents.config;

import org.springframework.security.core.Authentication;

/** The system that sent a request, known from its token and never from the request's content. */
public enum Caller {
  ENGINE,
  BACKEND;

  public static Caller of(Authentication authentication) {
    return (Caller) authentication.getPrincipal();
  }
}
