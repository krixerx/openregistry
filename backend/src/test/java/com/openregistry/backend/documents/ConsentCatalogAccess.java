package com.openregistry.backend.documents;

import com.openregistry.backend.consent.ConsentCatalog;
import java.io.IOException;
import java.util.Map;

/** Opens the co-signing descriptors to this package's tests. */
final class ConsentCatalogAccess {

  private ConsentCatalogAccess() {}

  static Map<String, ConsentCatalog.Descriptor> descriptors() throws IOException {
    ConsentCatalog consentCatalog = new ConsentCatalog(new String[] {"classpath*:consent/*.yaml"});
    return consentCatalog.all();
  }
}
