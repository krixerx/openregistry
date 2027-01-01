package com.openregistry.engine;

import org.cibseven.bpm.engine.variable.Variables;
import org.cibseven.bpm.engine.variable.value.StringValue;
import org.springframework.stereotype.Component;

/**
 * The bean {@code pdf}, which running processes name: keeps a certificate's token out of storage.
 */
@Component("pdf")
public class PdfHelper {

  /** Readable only within the same transaction and never written to the database. */
  public StringValue transientName(String name) {
    return Variables.stringValue(name, true);
  }
}
