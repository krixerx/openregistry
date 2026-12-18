package com.openregistry.backend.persons;

import java.util.List;

/** A person in the neutral model of the Patchbay person integrations ({@code person}). */
public record Person(
    String id, String personalCode, String givenName, String familyName, List<Contact> contacts) {

  /** One contact; {@code name} is set when the relation is not {@code self}. */
  public record Contact(String kind, String value, String relation, String name, Boolean primary) {}
}
