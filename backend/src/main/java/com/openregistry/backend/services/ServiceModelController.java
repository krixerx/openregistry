package com.openregistry.backend.services;

import com.openregistry.backend.errors.ApiError;
import com.openregistry.backend.forms.CallerEngine;
import com.openregistry.backend.forms.CallerEngine.EngineException;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * A service's flow (JWT class): the steps and sequence flows of its latest BPMN, without the
 * expressions, connectors and groups the XML also holds. Read with the caller's own Bearer.
 */
@RestController
public class ServiceModelController {

  private static final Logger log = LoggerFactory.getLogger(ServiceModelController.class);

  private static final Pattern PROCESS_KEY = Pattern.compile("^[A-Za-z][A-Za-z0-9_-]{0,63}$");

  private final CallerEngine engine;

  public ServiceModelController(CallerEngine engine) {
    this.engine = engine;
  }

  @GetMapping("/api/services/{key}/model")
  public ServiceModel model(@PathVariable String key) {
    if (!PROCESS_KEY.matcher(key).matches()) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
    String xml = engine.processXml(bearer(), key).path("bpmn20Xml").asString(null);
    if (xml == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
    return ServiceModel.parse(key, xml);
  }

  @ExceptionHandler(EngineException.class)
  public ResponseEntity<ApiError> engineFailed(EngineException e) {
    HttpStatus status =
        e.status() == 403 || e.status() == 404 ? HttpStatus.NOT_FOUND : HttpStatus.BAD_GATEWAY;
    if (status == HttpStatus.BAD_GATEWAY) {
      log.warn("Engine call for a service model failed with {}", e.status());
    }
    return ResponseEntity.status(status)
        .body(
            status == HttpStatus.NOT_FOUND
                ? ApiError.forStatus(status)
                : new ApiError("engine_failed", "The engine could not be reached."));
  }

  private static String bearer() {
    if (SecurityContextHolder.getContext().getAuthentication()
        instanceof JwtAuthenticationToken j) {
      return j.getToken().getTokenValue();
    }
    throw new IllegalStateException("/api/services is served only to a JWT caller");
  }
}
