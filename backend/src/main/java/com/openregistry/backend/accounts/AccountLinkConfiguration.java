package com.openregistry.backend.accounts;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers {@link AccountLinkFilter} on the API paths, after Spring Security's chain ({@code
 * -100}) and {@code MdcUserFilter} ({@code -99}), so the token is already verified when it runs.
 */
@Configuration
public class AccountLinkConfiguration {

  private static final int AFTER_MDC_USER_FILTER = -98;

  @Bean
  public FilterRegistrationBean<AccountLinkFilter> accountLinkFilter(AccountLinker linker) {
    FilterRegistrationBean<AccountLinkFilter> registration =
        new FilterRegistrationBean<>(new AccountLinkFilter(linker));
    registration.addUrlPatterns("/api/*");
    registration.setOrder(AFTER_MDC_USER_FILTER);
    return registration;
  }
}
