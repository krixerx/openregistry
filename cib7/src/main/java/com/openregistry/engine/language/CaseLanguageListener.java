package com.openregistry.engine.language;

import java.util.List;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.ExecutionListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Sets {@link CaseLanguage#VARIABLE} when a process starts. A REST start runs this listener on the
 * request thread, so the header is read here; a start without a request (message, timer, job) gets
 * the default language.
 *
 * <p>A value already present and among the configured languages is kept: a called process receives
 * its parent's language that way, and only administrators can put it in a start body.
 */
public class CaseLanguageListener implements ExecutionListener {

  private static final Logger LOG = LoggerFactory.getLogger(CaseLanguageListener.class);

  private final List<String> languages;

  public CaseLanguageListener() {
    this(Languages.configured().all());
  }

  CaseLanguageListener(List<String> languages) {
    this.languages = List.copyOf(languages);
  }

  @Override
  public void notify(DelegateExecution execution) {
    Object existing = execution.getVariable(CaseLanguage.VARIABLE);
    if (existing instanceof String value && languages.contains(value)) {
      return;
    }
    String language = CaseLanguage.resolve(acceptLanguage(), languages);
    execution.setVariable(CaseLanguage.VARIABLE, language);
    LOG.debug("Case {} language {}", execution.getProcessInstanceId(), language);
  }

  private static String acceptLanguage() {
    RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
    if (attributes instanceof ServletRequestAttributes servlet) {
      return servlet.getRequest().getHeader("Accept-Language");
    }
    return null;
  }
}
