package com.openregistry.engine.owner;

import java.util.List;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.impl.context.Context;
import org.cibseven.bpm.engine.impl.interceptor.CommandContext;

/** Who owns a case: the person staff started it for, else the user who started it. */
public final class CaseOwner {

  public static final String ON_BEHALF_OF = "onBehalfOf";
  public static final String ASSISTED_BY = "assistedBy";
  public static final String APPLICANT_CODE = "applicantCode";
  public static final String PERSON_SNAPSHOT = "personSnapshot";

  public static final List<String> VARIABLES =
      List.of(ON_BEHALF_OF, ASSISTED_BY, APPLICANT_CODE, PERSON_SNAPSHOT);

  /** An owner without an account. User names cannot contain {@code :}. */
  public static final String PERSON_PREFIX = "person:";

  private CaseOwner() {}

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
