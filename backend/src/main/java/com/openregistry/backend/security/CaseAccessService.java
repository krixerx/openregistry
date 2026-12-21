package com.openregistry.backend.security;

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
 * Per-case authorization for every case endpoint, from the backend's case history record.
 *
 * <p>Rule: the {@code civil-servant} and {@code openregistry-admin} realm roles may access any case
 * that exists; everyone else only the cases they started. A deleted draft exists for nobody.
 * Unknown ids resolve to no access, which callers surface as 404 so probing leaks nothing.
 *
 * <p>Only for an id the backend holds no record of yet (a case started a moment ago, before its
 * first event arrived) does the rule ask the engine's runtime: the instance must be running and,
 * for an applicant, its {@code initiator} variable must name the caller. It never reads engine
 * history, so the answer is the same a day or a year after the case ended.
 */
@Service
public class CaseAccessService {

  /** Realm roles that may see any case (back-office reviewers + admins). */
  public static final Set<String> REVIEWER_ROLES = Set.of("civil-servant", "openregistry-admin");

  /** Upper bound on the cases {@link #ownCaseIds} returns. */
  public static final int MAX_OWN_CASES = 1000;

  private static final String INITIATOR = "initiator";

  private final CaseHistoryReader records;
  private final EngineClient engine;

  public CaseAccessService(CaseHistoryReader records, EngineClient engine) {
    this.records = records;
    this.engine = engine;
  }

  /** Whether the authenticated caller may access this case. */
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
    Optional<CaseHistory> record = records.find(processInstanceId);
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
        ? engine.runningInstanceExists(processInstanceId)
        : me.equals(engine.getStringVariable(processInstanceId, INITIATOR));
  }

  /**
   * Whether the authenticated caller started this case. Narrower than {@link #canAccessCase}:
   * reviewers may read every case but act as the applicant on none.
   */
  public boolean isCaseStarter(String processInstanceId) {
    String me = callerUsername();
    return me != null && me.equals(starterOf(processInstanceId));
  }

  /**
   * Who started the case: the record's starter, or for a case without a record yet the running
   * instance's {@code initiator}. {@code null} for a deleted draft or an unknown case.
   */
  public String starterOf(String processInstanceId) {
    Optional<CaseHistory> record = records.find(processInstanceId);
    if (record.isPresent()) {
      if (record.get().isDeleted()) {
        return null;
      }
      if (record.get().getStartedBy() != null) {
        return record.get().getStartedBy();
      }
    }
    return engine.getStringVariable(processInstanceId, INITIATOR);
  }

  /**
   * The civil servant who started an assisted case for its owner, from the case history record;
   * {@code null} for a self-started, deleted or unrecorded case.
   */
  public String assistedByOf(String processInstanceId) {
    return records
        .find(processInstanceId)
        .filter(record -> !record.isDeleted())
        .map(CaseHistory::getAssistedBy)
        .orElse(null);
  }

  /**
   * Usernames that completed one of the case's user steps; a civil servant who acted on a case may
   * have staged an upload for it.
   */
  public Set<String> completedStepAssignees(String processInstanceId) {
    return records.completedUserStepAssignees(processInstanceId);
  }

  /**
   * Ids of the cases the caller started, running or ended. Deliberately the starter rule for every
   * role: a reviewer may read any case, but "my" cases are only the ones they applied for.
   */
  public List<String> ownCaseIds() {
    String me = callerUsername();
    return me == null ? List.of() : records.idsStartedBy(me, MAX_OWN_CASES);
  }

  /** Whether the caller holds a reviewer realm role. */
  public boolean isReviewer() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    return auth instanceof JwtAuthenticationToken jwt
        && realmRoles(jwt).stream().anyMatch(REVIEWER_ROLES::contains);
  }

  /** The caller's Keycloak username, or {@code null} without a JWT that names one. */
  public String callerUsername() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    return auth instanceof JwtAuthenticationToken jwt ? username(jwt) : null;
  }

  private static String username(JwtAuthenticationToken jwt) {
    String me = jwt.getToken().getClaimAsString("preferred_username");
    return me == null || me.isBlank() ? null : me;
  }

  /**
   * The caller's realm roles as granted for this request, not as the token lists them: outside the
   * back office the back-office roles are removed (BackofficeAccessFilter).
   */
  private static List<String> realmRoles(JwtAuthenticationToken jwt) {
    return jwt.getAuthorities().stream()
        .map(GrantedAuthority::getAuthority)
        .filter(a -> a.startsWith("ROLE_"))
        .map(a -> a.substring("ROLE_".length()))
        .toList();
  }
}
