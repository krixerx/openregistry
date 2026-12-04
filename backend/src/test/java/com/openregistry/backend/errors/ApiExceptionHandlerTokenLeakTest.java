package com.openregistry.backend.errors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.links.CapabilityLinkVerifier;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** Refusals on capability paths are logged by route, so the token in the path stays out of logs. */
@SpringBootTest
@AutoConfigureMockMvc
class ApiExceptionHandlerTokenLeakTest {

  private static final String TOKEN = "eyJsZWFrIjoidG9rZW4ifQ.c2lnbmF0dXJlLXNlY3JldA";

  @Autowired MockMvc mvc;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;
  @MockitoBean EngineClient engine;
  @MockitoBean CapabilityLinkVerifier verifier;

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

  private List<String> logged() {
    List<String> texts = new ArrayList<>();
    for (ILoggingEvent event : appender.list) {
      texts.add(event.getFormattedMessage());
      for (IThrowableProxy t = event.getThrowableProxy(); t != null; t = t.getCause()) {
        texts.add(String.valueOf(t.getMessage()));
      }
    }
    return texts;
  }

  @Test
  void anUnreadableConsentBodyIsLoggedByRouteWithoutTheToken() throws Exception {
    mvc.perform(
            post("/api/public/consent/owner/" + TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{not json"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("bad_request"));

    assertThat(logged())
        .containsExactly(
            "Refused POST /api/public/consent/{purpose}/{token} with 400:"
                + " HttpMessageNotReadableException");
  }

  @Test
  void aFailedPaymentCheckoutIsLoggedByRouteWithoutTheToken() throws Exception {
    when(verifier.verifySignature(anyString(), any()))
        .thenThrow(new IllegalStateException("verifier down"));

    mvc.perform(post("/api/public/payments/" + TOKEN + "/checkout"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.code").value("internal_error"));

    assertThat(logged())
        .first()
        .isEqualTo("Request POST /api/public/payments/{token}/checkout failed");
    assertThat(logged()).noneMatch(text -> text.contains(TOKEN));
  }

  @Test
  void anUnmatchedPublicPathIsLoggedWithItsSegmentsMasked() throws Exception {
    mvc.perform(get("/api/public/payments/" + TOKEN + "/nothing-here"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
    mvc.perform(get("/api/public/" + TOKEN))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));

    assertThat(logged())
        .containsExactly("Not found GET /api/public/payments/*/*", "Not found GET /api/public/*");
  }
}
