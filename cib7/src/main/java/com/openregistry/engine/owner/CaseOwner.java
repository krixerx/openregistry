package com.openregistry.engine.owner;

import java.util.List;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.impl.context.Context;
import org.cibseven.bpm.engine.impl.interceptor.CommandContext;

/**
 * Who owns a case: the person a civil servant started it for ({@code onBehalfOf}, a username or
 * {@code person:<id>} for a person without a linked account), else the user who started it. The
 * assisted-start variables are system-owned, so only the backend's account and an administrator can
 * set them at start.
 */
public final class CaseOwner {

  public static final String ON_BEHALF_OF = "onBehalfOf";
  public static final String ASSISTED_BY = "assistedBy";
  public static final String APPLICANT_CODE = "applicantCode";
  public static final String PERSON_SNAPSHOT = "personSnapshot";

  /** The variables an assisted start sets; no client may write them. */
  public static final List<String> VARIABLES =
      List.of(ON_BEHALF_OF, ASSISTED_BY, APPLICANT_CODE, PERSON_SNAPSHOT);

  /** Prefix of a case owner who has no linked account; usernames cannot contain {@code :}. */
  public static final String PERSON_PREFIX = "person:";

  private CaseOwner() {}

  /** The owner at process start: {@code onBehalfOf} when set, else the authenticated user. */
  public static String of(DelegateExecution execution) {
    if (execution.getVariable(ON_BEHALF_OF) instanceof String owner && !owner.isBlank()) {
      return owner;
    }
    CommandContext ctx = Context.getCommandContext();
    return ctx == null ? null : ctx.getAuthenticatedUserId();
  }

  public static boolean isPerson(String owner) {
    return owner != null && owner.startsWith(PERSON_PREFIX);
  }
}
