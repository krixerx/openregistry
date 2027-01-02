package com.openregistry.backend.errors;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.server.ResponseStatusException;

/** What the handler logs for a refusal or failure. */
class ApiExceptionHandlerLoggingTest {

  private final ApiExceptionHandler apiExceptionHandler = new ApiExceptionHandler();
  private final Logger logger = (Logger) LoggerFactory.getLogger(ApiExceptionHandler.class);
  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
  private Level previousLevel;

  @BeforeEach
  void capture() {
    previousLevel = logger.getLevel();
    logger.setLevel(Level.DEBUG);
    appender.start();
    logger.addAppender(appender);
  }

  @AfterEach
  void release() {
    logger.detachAppender(appender);
    logger.setLevel(previousLevel);
  }

  private List<Level> levelsAfter(HttpStatus status) throws Exception {
    var request =
        new ServletWebRequest(new MockHttpServletRequest("GET", "/api/public/nothing/here"));
    assertEquals(
        status,
        apiExceptionHandler
            .handleException(new ResponseStatusException(status), request)
            .getStatusCode());
    return appender.list.stream().map(ILoggingEvent::getLevel).toList();
  }

  @Test
  void notFoundIsLoggedAtDebugOnly() throws Exception {
    assertEquals(List.of(Level.DEBUG), levelsAfter(HttpStatus.NOT_FOUND));
  }

  @Test
  void otherRefusalsStayAtWarn() throws Exception {
    assertEquals(List.of(Level.WARN), levelsAfter(HttpStatus.CONFLICT));
  }

  @Test
  void serverErrorsStayAtError() throws Exception {
    assertEquals(List.of(Level.ERROR), levelsAfter(HttpStatus.BAD_GATEWAY));
  }

  @Test
  void aPathWithoutARouteIsLoggedWithEverySegmentAfterThePublicAreaMasked() {
    assertEquals(
        "/api/public/consent/*/*/*",
        ApiExceptionHandler.masked("/api/public/consent/owner/secret-token/send"));
    assertEquals("/api/public/*/*", ApiExceptionHandler.masked("/api/public/Tok3n.x/y"));
    assertEquals("/api/public/services", ApiExceptionHandler.masked("/api/public/services"));
    assertEquals("/api/cases/abc", ApiExceptionHandler.masked("/api/cases/abc"));
  }
}
