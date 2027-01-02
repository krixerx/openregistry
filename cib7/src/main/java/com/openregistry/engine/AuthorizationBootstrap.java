package com.openregistry.engine;

import java.util.Arrays;
import java.util.List;
import org.cibseven.bpm.engine.AuthorizationService;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.authorization.Authorization;
import org.cibseven.bpm.engine.authorization.Permission;
import org.cibseven.bpm.engine.authorization.Permissions;
import org.cibseven.bpm.engine.authorization.ProcessDefinitionPermissions;
import org.cibseven.bpm.engine.authorization.Resource;
import org.cibseven.bpm.engine.authorization.Resources;
import org.cibseven.bpm.engine.impl.persistence.entity.AuthorizationEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Creates and corrects the grants of each group at every start, the only place for them. A grant
 * only adds access, so a wildcard opens every case (docs/cib7.md).
 */
@Component
public class AuthorizationBootstrap {

  private static final Logger LOG = LoggerFactory.getLogger(AuthorizationBootstrap.class);

  // Engine group ids have no leading slash, unlike the Keycloak paths.
  public static final String APPLICANT_GROUP = "applicant";
  static final String CIVIL_SERVANT_GROUP = "civil-servant";
  static final String BUSINESS_GROUP = "openregistry-business";

  private final ProcessEngine processEngine;

  public AuthorizationBootstrap(ProcessEngine processEngine) {
    this.processEngine = processEngine;
  }

  @EventListener(ApplicationReadyEvent.class)
  public void grantAuthorizations() {
    AuthorizationService authorizationService = processEngine.getAuthorizationService();

    grantApplicant(authorizationService);
    grantCivilServant(authorizationService);
    grantBusiness(authorizationService);

    // A database may still hold these from an earlier version.
    revoke(authorizationService, APPLICANT_GROUP, Resources.TASK, "*");
    revoke(authorizationService, CIVIL_SERVANT_GROUP, Resources.TASK, "*");
  }

  /** {@code PROCESS_INSTANCE:* CREATE} is needed to start a case and opens no existing one. */
  private void grantApplicant(AuthorizationService authorizationService) {
    grant(
        authorizationService,
        APPLICANT_GROUP,
        Resources.PROCESS_DEFINITION,
        "*",
        ProcessDefinitionPermissions.READ,
        ProcessDefinitionPermissions.CREATE_INSTANCE);
    grant(
        authorizationService, APPLICANT_GROUP, Resources.PROCESS_INSTANCE, "*", Permissions.CREATE);
  }

  /**
   * {@code RETRY_JOB} is the narrowest permission for retrying a job; {@code UPDATE_INSTANCE} would
   * also allow changing variables.
   */
  private void grantCivilServant(AuthorizationService authorizationService) {
    grant(
        authorizationService,
        CIVIL_SERVANT_GROUP,
        Resources.PROCESS_DEFINITION,
        "*",
        ProcessDefinitionPermissions.READ,
        ProcessDefinitionPermissions.READ_INSTANCE,
        ProcessDefinitionPermissions.READ_HISTORY,
        ProcessDefinitionPermissions.READ_TASK,
        ProcessDefinitionPermissions.RETRY_JOB);
  }

  /** Wider than what the backend does; {@code BusinessAccountFilter} narrows it to its calls. */
  private void grantBusiness(AuthorizationService authorizationService) {
    grant(
        authorizationService,
        BUSINESS_GROUP,
        Resources.PROCESS_DEFINITION,
        "*",
        ProcessDefinitionPermissions.READ,
        ProcessDefinitionPermissions.READ_INSTANCE,
        ProcessDefinitionPermissions.CREATE_INSTANCE,
        ProcessDefinitionPermissions.UPDATE_INSTANCE,
        ProcessDefinitionPermissions.DELETE_INSTANCE,
        ProcessDefinitionPermissions.READ_TASK,
        ProcessDefinitionPermissions.TASK_ASSIGN,
        ProcessDefinitionPermissions.TASK_WORK);
    grant(
        authorizationService, BUSINESS_GROUP, Resources.PROCESS_INSTANCE, "*", Permissions.CREATE);
    grant(authorizationService, BUSINESS_GROUP, Resources.DEPLOYMENT, "*", Permissions.READ);
    grant(
        authorizationService,
        BUSINESS_GROUP,
        Resources.AUTHORIZATION,
        "*",
        Permissions.READ,
        Permissions.CREATE);
  }

  private void grant(
      AuthorizationService authorizationService,
      String group,
      Resource resource,
      String resourceId,
      Permission... permissions) {
    List<Authorization> existing = find(authorizationService, group, resource, resourceId);
    Authorization authorization;
    if (existing.isEmpty()) {
      authorization = authorizationService.createNewAuthorization(Authorization.AUTH_TYPE_GRANT);
      authorization.setGroupId(group);
      authorization.setResource(resource);
      authorization.setResourceId(resourceId);
    } else {
      authorization = existing.get(0);
      if (hasExactly(authorization, permissions)) {
        return;
      }
    }
    authorization.setPermissions(new Permission[0]);
    for (Permission permission : permissions) {
      authorization.addPermission(permission);
    }
    authorizationService.saveAuthorization(authorization);
    LOG.info(
        "Granted {} on {}:{} to group {}",
        Arrays.toString(permissions),
        resource.resourceName(),
        resourceId,
        group);
  }

  private void revoke(
      AuthorizationService authorizationService, String group, Resource resource, String id) {
    for (Authorization authorization : find(authorizationService, group, resource, id)) {
      authorizationService.deleteAuthorization(authorization.getId());
      LOG.info("Removed grant on {}:{} from group {}", resource.resourceName(), id, group);
    }
  }

  private static List<Authorization> find(
      AuthorizationService authorizationService,
      String group,
      Resource resource,
      String resourceId) {
    return authorizationService
        .createAuthorizationQuery()
        .authorizationType(Authorization.AUTH_TYPE_GRANT)
        .resourceType(resource)
        .resourceId(resourceId)
        .groupIdIn(group)
        .list();
  }

  /** Compares the stored bit mask, so a grant with extra permissions also counts as different. */
  private static boolean hasExactly(Authorization authorization, Permission[] permissions) {
    if (!(authorization instanceof AuthorizationEntity entity)) {
      return false;
    }
    int wanted = 0;
    for (Permission permission : permissions) {
      wanted |= permission.getValue();
    }
    return entity.getPermissions() == wanted;
  }
}
