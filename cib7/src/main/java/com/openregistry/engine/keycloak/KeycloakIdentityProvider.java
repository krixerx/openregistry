package com.openregistry.engine.keycloak;

import org.cibseven.community.keycloak.plugin.KeycloakIdentityProviderPlugin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Makes the engine read users and groups from Keycloak; settings in {@code
 * plugin.identity.keycloak}.
 */
@Component
@ConfigurationProperties(prefix = "plugin.identity.keycloak")
public class KeycloakIdentityProvider extends KeycloakIdentityProviderPlugin {}
