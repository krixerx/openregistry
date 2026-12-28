package com.openregistry.engine.authorization;

import com.openregistry.engine.owner.CaseOwner;
import java.util.LinkedHashSet;
import java.util.Set;
import org.cibseven.bpm.engine.authorization.Authorization;
import org.cibseven.bpm.engine.authorization.HistoricProcessInstancePermissions;
import org.cibseven.bpm.engine.authorization.Permission;
import org.cibseven.bpm.engine.authorization.ProcessInstancePermissions;
import org.cibseven.bpm.engine.authorization.Resource;
import org.cibseven.bpm.engine.authorization.Resources;
import org.cibseven.bpm.engine.authorization.TaskPermissions;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.DelegateTask;
import org.cibseven.bpm.engine.delegate.ExecutionListener;
import org.cibseven.bpm.engine.delegate.TaskListener;
import org.cibseven.bpm.engine.impl.AuthorizationQueryImpl;
import org.cibseven.bpm.engine.impl.context.Context;
import org.cibseven.bpm.engine.impl.interceptor.CommandContext;
import org.cibseven.bpm.engine.impl.persistence.entity.AuthorizationEntity;
import org.cibseven.bpm.engine.impl.persistence.entity.ExecutionEntity;

/**
 * Gives the case owner read access to that one case at its start, and to each of its user tasks
 * when it opens (docs/cib7.md).
 */
public class InitiatorAuthorizationListener implements ExecutionListener, TaskListener {

  @Override
  public void notify(DelegateExecution execution) {
    CommandContext ctx = Context.getCommandContext();
    String userId = CaseOwner.of(execution);
    if (ctx == null || userId == null) {
      return;
    }
    String processInstanceId = execution.getProcessInstanceId();
    String rootProcessInstanceId =
        execution instanceof ExecutionEntity entity ? entity.getRootProcessInstanceId() : null;
    ctx.runWithoutAuthorization(
        () -> {
          grant(
              ctx,
              userId,
              Resources.PROCESS_INSTANCE,
              processInstanceId,
              rootProcessInstanceId,
              ProcessInstancePermissions.READ);
          grant(
              ctx,
              userId,
              Resources.HISTORIC_PROCESS_INSTANCE,
              processInstanceId,
              rootProcessInstanceId,
              HistoricProcessInstancePermissions.READ);
          return null;
        });
  }

  @Override
  public void notify(DelegateTask task) {
    CommandContext ctx = Context.getCommandContext();
    String processInstanceId = task.getProcessInstanceId();
    if (ctx == null || processInstanceId == null) {
      return;
    }
    ctx.runWithoutAuthorization(
        () -> {
          for (String userId : instanceReaders(ctx, processInstanceId)) {
            if (!userId.equals(task.getAssignee())) {
              grant(ctx, userId, Resources.TASK, task.getId(), null, TaskPermissions.READ);
            }
          }
          return null;
        });
  }

  /** Searches the cache too: at the first task the start grant is not in the database yet. */
  private static Set<String> instanceReaders(CommandContext ctx, String processInstanceId) {
    Set<String> users = new LinkedHashSet<>();
    for (AuthorizationEntity cached :
        ctx.getDbEntityManager().getCachedEntitiesByType(AuthorizationEntity.class)) {
      if (cached.getAuthorizationType() == Authorization.AUTH_TYPE_GRANT
          && cached.getResourceType() == Resources.PROCESS_INSTANCE.resourceType()
          && processInstanceId.equals(cached.getResourceId())
          && cached.getUserId() != null) {
        users.add(cached.getUserId());
      }
    }
    AuthorizationQueryImpl query = new AuthorizationQueryImpl();
    query
        .resourceType(Resources.PROCESS_INSTANCE)
        .resourceId(processInstanceId)
        .authorizationType(Authorization.AUTH_TYPE_GRANT);
    for (Authorization stored :
        ctx.getAuthorizationManager().selectAuthorizationByQueryCriteria(query)) {
      if (stored.getUserId() != null) {
        users.add(stored.getUserId());
      }
    }
    return users;
  }

  /** Extends an existing grant, because the table allows one row per user and resource. */
  private static void grant(
      CommandContext ctx,
      String userId,
      Resource resource,
      String resourceId,
      String rootProcessInstanceId,
      Permission permission) {
    AuthorizationEntity existing = findCached(ctx, userId, resource, resourceId);
    if (existing == null) {
      existing =
          ctx.getAuthorizationManager()
              .findAuthorizationByUserIdAndResourceId(
                  Authorization.AUTH_TYPE_GRANT, userId, resource, resourceId);
    }
    if (existing != null) {
      if (!existing.isPermissionGranted(permission)) {
        existing.addPermission(permission);
      }
      return;
    }
    AuthorizationEntity authorization = new AuthorizationEntity(Authorization.AUTH_TYPE_GRANT);
    authorization.setUserId(userId);
    authorization.setResource(resource);
    authorization.setResourceId(resourceId);
    authorization.setRootProcessInstanceId(rootProcessInstanceId);
    authorization.addPermission(permission);
    ctx.getAuthorizationManager().insert(authorization);
  }

  private static AuthorizationEntity findCached(
      CommandContext ctx, String userId, Resource resource, String resourceId) {
    for (AuthorizationEntity cached :
        ctx.getDbEntityManager().getCachedEntitiesByType(AuthorizationEntity.class)) {
      if (cached.getAuthorizationType() == Authorization.AUTH_TYPE_GRANT
          && cached.getResourceType() == resource.resourceType()
          && resourceId.equals(cached.getResourceId())
          && userId.equals(cached.getUserId())) {
        return cached;
      }
    }
    return null;
  }
}
