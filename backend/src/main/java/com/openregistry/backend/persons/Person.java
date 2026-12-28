package com.openregistry.backend.persons;

import java.util.List;

/** A person as Patchbay's person integrations describe one. */
public record Person(
    String id, String personalCode, String givenName, String familyName, List<Contact> contacts) {

  /** {@code name} is set only when the contact belongs to someone else. */
  public record Contact(String kind, String value, String relation, String name, Boolean primary) {}
}
