package com.openregistry.documents.rendering;

/** No PDF came back. The message names the kind of failure and never holds text of the document. */
public class RenderFailedException extends RuntimeException {

  private final boolean temporary;

  RenderFailedException(String kind, boolean temporary) {
    super(kind);
    this.temporary = temporary;
  }

  /** Whether the same request can succeed later. */
  public boolean isTemporary() {
    return temporary;
  }
}
