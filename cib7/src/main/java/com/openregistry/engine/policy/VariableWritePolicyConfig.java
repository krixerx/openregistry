package com.openregistry.engine.policy;

import java.util.Set;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.RepositoryService;
import org.cibseven.bpm.engine.RuntimeService;
import org.cibseven.bpm.engine.TaskService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.jersey.autoconfigure.JerseyApplicationPath;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Puts {@link BackofficeAccessFilter}, {@link BusinessAccountFilter} and then {@link
 * VariableWritePolicyFilter} on {@code /engine-rest/*} right after the CIB seven security starter's
 * engine authentication filter.
 *
 * <p>The starter validates the Bearer JWT in the Spring Security chain and then, in a servlet
 * filter at {@code DEFAULT_FILTER_ORDER + 1}, sets the caller and their groups on the engine's
 * {@link IdentityService}. The policy needs that user, so it runs one step later, and the starter's
 * filter clears the user only after the whole chain has returned.
 */
@Configuration
public class VariableWritePolicyConfig {

  @Bean
  FilterRegistrationBean<VariableWritePolicyFilter> variableWritePolicyFilter(
      JerseyApplicationPath applicationPath,
      VariablePolicyRegistry variablePolicyRegistry,
      FormSchemaRegistry formSchemaRegistry,
      IdentityService identityService,
      TaskService taskService,
      RepositoryService repositoryService,
      @Value("${plugin.identity.keycloak.administratorGroupName:openregistry-admin}")
          String adminGroup) {
    FilterRegistrationBean<VariableWritePolicyFilter> registration =
        new FilterRegistrationBean<>(
            new VariableWritePolicyFilter(
                variablePolicyRegistry,
                formSchemaRegistry,
                identityService,
                taskService,
                repositoryService,
                adminGroup));
    registration.setOrder(SecurityFilterProperties.DEFAULT_FILTER_ORDER + 4);
    registration.addUrlPatterns(applicationPath.getPath() + "/*");
    return registration;
  }

  @Bean
  FilterRegistrationBean<BackofficeAccessFilter> backofficeAccessFilter(
      JerseyApplicationPath applicationPath,
      IdentityService identityService,
      TaskService taskService,
      @Value("${app.backoffice.client-id}") String clientId,
      @Value("${app.backoffice.groups}") Set<String> groups,
      @Value("${app.backoffice.ingress-token}") String ingressToken) {
    FilterRegistrationBean<BackofficeAccessFilter> registration =
        new FilterRegistrationBean<>(
            new BackofficeAccessFilter(
                identityService, taskService, clientId, groups, ingressToken));
    registration.setOrder(SecurityFilterProperties.DEFAULT_FILTER_ORDER + 2);
    registration.addUrlPatterns(applicationPath.getPath() + "/*");
    return registration;
  }

  @Bean
  FilterRegistrationBean<BusinessAccountFilter> businessAccountFilter(
      JerseyApplicationPath applicationPath,
      IdentityService identityService,
      RuntimeService runtimeService,
      RepositoryService repositoryService,
      TaskService taskService,
      @Value("${app.business-account.group:openregistry-business}") String group,
      @Value("${app.business-account.client-id:openregistry-business}") String clientId,
      @Value("${app.business-account.reviewer-groups:civil-servant}") Set<String> reviewerGroups) {
    FilterRegistrationBean<BusinessAccountFilter> registration =
        new FilterRegistrationBean<>(
            new BusinessAccountFilter(
                identityService,
                runtimeService,
                repositoryService,
                taskService,
                group,
                clientId,
                reviewerGroups));
    registration.setOrder(SecurityFilterProperties.DEFAULT_FILTER_ORDER + 3);
    registration.addUrlPatterns(applicationPath.getPath() + "/*");
    return registration;
  }
}
