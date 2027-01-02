package com.openregistry.backend.accounts;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Runs {@link AccountLinkFilter} after Spring Security (-100) and {@code MdcUserFilter} (-99), so
 * the token is already verified.
 */
@Configuration
public class AccountLinkConfiguration {

  private static final int AFTER_MDC_USER_FILTER = -98;

  @Bean
  public FilterRegistrationBean<AccountLinkFilter> accountLinkFilter(AccountLinker accountLinker) {
    FilterRegistrationBean<AccountLinkFilter> registration =
        new FilterRegistrationBean<>(new AccountLinkFilter(accountLinker));
    registration.addUrlPatterns("/api/*");
    registration.setOrder(AFTER_MDC_USER_FILTER);
    return registration;
  }
}
