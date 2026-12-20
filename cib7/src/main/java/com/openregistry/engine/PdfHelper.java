package com.openregistry.engine;

import java.util.Base64;
import org.cibseven.bpm.engine.variable.Variables;
import org.cibseven.bpm.engine.variable.value.BytesValue;
import org.cibseven.bpm.engine.variable.value.StringValue;
import org.springframework.stereotype.Component;

/**
 * Base64 and byte[] bridge for PDFs, exposed to BPMN and payload templates as the bean {@code pdf}.
 * A String variable over 4000 characters fails the history flush, so a kept PDF is {@code byte[]};
 * {@link #transientBytes} keeps it out of the database altogether.
 */
@Component("pdf")
public class PdfHelper {

  public byte[] decode(String base64) {
    return Base64.getDecoder().decode(base64);
  }

  public String encode(byte[] bytes) {
    return Base64.getEncoder().encodeToString(bytes);
  }

  /**
   * The decoded bytes as a transient value: readable by the following tasks and templates of the
   * same transaction, and never written to {@code ACT_RU_VARIABLE} or history.
   */
  public BytesValue transientBytes(String base64) {
    return Variables.byteArrayValue(decode(base64), true);
  }

  /** A transient text, for a PDF's filename when it carries case data such as a company name. */
  public StringValue transientName(String name) {
    return Variables.stringValue(name, true);
  }
}
