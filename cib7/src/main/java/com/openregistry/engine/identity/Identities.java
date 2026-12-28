package com.openregistry.engine.identity;

import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.impl.identity.Authentication;

/** Helpers of the identity listeners. */
final class Identities {

  private Identities() {}

  static String processKey(String processDefinitionId) {
    if (processDefinitionId == null) {
      return null;
    }
    int colon = processDefinitionId.indexOf(':');
    return colon < 0 ? processDefinitionId : processDefinitionId.substring(0, colon);
  }

  static String currentUserId(IdentityService identityService) {
    Authentication authentication = identityService.getCurrentAuthentication();
    return authentication == null ? null : authentication.getUserId();
  }
}
