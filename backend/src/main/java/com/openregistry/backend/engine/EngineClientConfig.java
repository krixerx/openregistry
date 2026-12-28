package com.openregistry.backend.engine;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.client.OAuth2ClientHttpRequestInterceptor;
import org.springframework.web.client.RestClient;

/**
 * The HTTP client of {@link EngineClient}, with the token of the {@code openregistry-business}
 * service account. Its token manager works without a request context.
 */
@Configuration
public class EngineClientConfig {

  /**
   * Fixed, because the default takes the name of the incoming caller and fails when there is none.
   */
  private static final Authentication ENGINE_PRINCIPAL =
      new AnonymousAuthenticationToken(
          "engine-client",
          "openregistry-business-engine-client",
          AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"));

  @Bean
  public RestClient engineRestClient(
      ClientRegistrationRepository registrations,
      OAuth2AuthorizedClientService authorizedClients,
      @Value("${app.engine-url}") String engineUrl) {
    AuthorizedClientServiceOAuth2AuthorizedClientManager manager =
        new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, authorizedClients);
    manager.setAuthorizedClientProvider(
        OAuth2AuthorizedClientProviderBuilder.builder().clientCredentials().build());

    OAuth2ClientHttpRequestInterceptor bearer = new OAuth2ClientHttpRequestInterceptor(manager);
    bearer.setClientRegistrationIdResolver(request -> "engine");
    bearer.setPrincipalResolver(request -> ENGINE_PRINCIPAL);

    // No RestClient.Builder bean: the web starter does not bring that auto-configuration.
    HttpClient http =
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(http);
    requests.setReadTimeout(Duration.ofSeconds(30));
    return RestClient.builder()
        .baseUrl(engineUrl + "/engine-rest")
        .requestFactory(requests)
        .requestInterceptor(bearer)
        .build();
  }
}
