package com.openregistry.backend.security;

import com.openregistry.backend.accounts.AccountLinkFilter;
import com.openregistry.backend.accounts.AccountLinks;
import com.openregistry.backend.casehistory.CaseHistory;
import com.openregistry.backend.casehistory.CaseHistoryReader;
import com.openregistry.backend.engine.EngineClient;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;

/**
 * Who may see a case: reviewers every case, others the ones they started (docs/security.md rule 6).
 * Asks the engine only when the case history has no record yet.
 */
@Service
public class CaseAccessService {

  public static final Set<String> REVIEWER_ROLES = Set.of("civil-servant", "openregistry-admin");

  public static final int MAX_OWN_CASES = 1000;

  private static final String INITIATOR = "initiator";
  private static final String APPLICANT_CODE = "applicantCode";

  private final CaseHistoryReader caseHistoryReader;
  private final EngineClient engineClient;
  private final AccountLinks accountLinks;

  public CaseAccessService(
      CaseHistoryReader caseHistoryReader, EngineClient engineClient, AccountLinks accountLinks) {
    this.caseHistoryReader = caseHistoryReader;
    this.engineClient = engineClient;
    this.accountLinks = accountLinks;
  }

  public boolean canAccessCase(String processInstanceId) {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (!(auth instanceof JwtAuthenticationToken jwt)) {
      return false;
    }
    boolean reviewer = realmRoles(jwt).stream().anyMatch(REVIEWER_ROLES::contains);
    String me = username(jwt);
    if (!reviewer && me == null) {
      return false;
    }
    Optional<CaseHistory> record = caseHistoryReader.find(processInstanceId);
    if (record.isPresent()) {
      if (record.get().isDeleted()) {
        return false;
      }
      if (reviewer) {
        return true;
      }
      if (record.get().getStartedBy() != null) {
        return me.equals(record.get().getStartedBy());
      }
    }
    return reviewer
        ? engineClient.runningInstanceExists(processInstanceId)
        : me.equals(engineClient.getStringVariable(processInstanceId, INITIATOR));
  }

  /** Narrower than {@link #canAccessCase}: a reviewer never acts as the applicant. */
  public boolean isCaseStarter(String processInstanceId) {
    String me = callerUsername();
    return me != null && me.equals(starterOf(processInstanceId));
  }

  /**
   * Also the person of an assisted case that has not moved to their account. Only for refusing
   * staff work on one's own case: {@link #isCaseStarter} is what gives an applicant rights.
   */
  public boolean isApplicant(String processInstanceId) {
    String me = callerUsername();
    if (me == null) {
      return false;
    }
    String starter = starterOf(processInstanceId);
    if (me.equals(starter)) {
      return true;
    }
    String code =
        caseHistoryReader.find(processInstanceId).map(CaseHistory::getApplicantCode).orElse(null);
    if (code == null && starter != null && starter.startsWith("person:")) {
      code = engineClient.getStringVariable(processInstanceId, APPLICANT_CODE);
    }
    return code != null
        && (code.equals(callerPersonalCode())
            || accountLinks.usernameOf(code).filter(me::equals).isPresent());
  }

  private static String callerPersonalCode() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    return auth instanceof JwtAuthenticationToken jwt
        ? jwt.getToken().getClaimAsString(AccountLinkFilter.CLAIM)
        : null;
  }

  /** Null for a deleted draft or an unknown case. */
  public String starterOf(String processInstanceId) {
    Optional<CaseHistory> record = caseHistoryReader.find(processInstanceId);
    if (record.isPresent()) {
      if (record.get().isDeleted()) {
        return null;
      }
      if (record.get().getStartedBy() != null) {
        return record.get().getStartedBy();
      }
    }
    return engineClient.getStringVariable(processInstanceId, INITIATOR);
  }

  /** For a reviewer too, only the cases they applied for. */
  public List<String> ownCaseIds() {
    String me = callerUsername();
    return me == null ? List.of() : caseHistoryReader.idsStartedBy(me, MAX_OWN_CASES);
  }

  public boolean isReviewer() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    return auth instanceof JwtAuthenticationToken jwt
        && realmRoles(jwt).stream().anyMatch(REVIEWER_ROLES::contains);
  }

  /** Null without a token that names a user. */
  public String callerUsername() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    return auth instanceof JwtAuthenticationToken jwt ? username(jwt) : null;
  }

  private static String username(JwtAuthenticationToken jwt) {
    String me = jwt.getToken().getClaimAsString("preferred_username");
    return me == null || me.isBlank() ? null : me;
  }

  /** From the authorities, not the token: outside the back office the staff roles are removed. */
  private static List<String> realmRoles(JwtAuthenticationToken jwt) {
    return jwt.getAuthorities().stream()
        .map(GrantedAuthority::getAuthority)
        .filter(a -> a.startsWith("ROLE_"))
        .map(a -> a.substring("ROLE_".length()))
        .toList();
  }
}
