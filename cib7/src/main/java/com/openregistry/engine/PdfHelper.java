package com.openregistry.engine;

import java.util.Base64;
import org.cibseven.bpm.engine.variable.Variables;
import org.cibseven.bpm.engine.variable.value.BytesValue;
import org.cibseven.bpm.engine.variable.value.StringValue;
import org.springframework.stereotype.Component;

/**
 * The bean {@code pdf}: base64 to bytes and back for BPMN and templates. A String over 4000
 * characters does not fit the history table, so a stored PDF is {@code byte[]}.
 */
@Component("pdf")
public class PdfHelper {

  public byte[] decode(String base64) {
    return Base64.getDecoder().decode(base64);
  }

  public String encode(byte[] bytes) {
    return Base64.getEncoder().encodeToString(bytes);
  }

  /** Readable only within the same transaction and never written to the database. */
  public BytesValue transientBytes(String base64) {
    return Variables.byteArrayValue(decode(base64), true);
  }

  /** For a file name that carries case data, such as a company name. */
  public StringValue transientName(String name) {
    return Variables.stringValue(name, true);
  }
}
