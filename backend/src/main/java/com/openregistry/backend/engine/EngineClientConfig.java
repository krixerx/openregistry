package com.openregistry.backend.engine;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2ClientCredentialsGrantRequest;
import org.springframework.security.oauth2.client.endpoint.RestClientClientCredentialsTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.client.OAuth2ClientHttpRequestInterceptor;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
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
      ClientRegistrationRepository clientRegistrationRepository,
      OAuth2AuthorizedClientService oauth2AuthorizedClientService,
      @Value("${app.engine-url}") String engineUrl) {
    AuthorizedClientServiceOAuth2AuthorizedClientManager manager =
        new AuthorizedClientServiceOAuth2AuthorizedClientManager(
            clientRegistrationRepository, oauth2AuthorizedClientService);
    manager.setAuthorizedClientProvider(
        OAuth2AuthorizedClientProviderBuilder.builder()
            .clientCredentials(
                c -> c.accessTokenResponseClient(tokenClient(Duration.ofSeconds(10))))
            .build());

    OAuth2ClientHttpRequestInterceptor bearer = new OAuth2ClientHttpRequestInterceptor(manager);
    bearer.setClientRegistrationIdResolver(request -> "engine");
    bearer.setPrincipalResolver(request -> ENGINE_PRINCIPAL);

    // No RestClient.Builder bean: the web starter does not bring that auto-configuration.
    return RestClient.builder()
        .baseUrl(engineUrl + "/engine-rest")
        .requestFactory(requests(Duration.ofSeconds(30)))
        .requestInterceptor(bearer)
        .build();
  }

  /** Spring's default client for the token request has no timeout. */
  static OAuth2AccessTokenResponseClient<OAuth2ClientCredentialsGrantRequest> tokenClient(
      Duration readTimeout) {
    RestClientClientCredentialsTokenResponseClient client =
        new RestClientClientCredentialsTokenResponseClient();
    client.setRestClient(
        RestClient.builder()
            .requestFactory(requests(readTimeout))
            .configureMessageConverters(
                converters ->
                    converters
                        .addCustomConverter(new FormHttpMessageConverter())
                        .addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter()))
            .defaultStatusHandler(new OAuth2ErrorResponseErrorHandler())
            .build());
    return client;
  }

  private static JdkClientHttpRequestFactory requests(Duration readTimeout) {
    HttpClient http =
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(http);
    requests.setReadTimeout(readTimeout);
    return requests;
  }
}
