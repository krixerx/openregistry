package com.openregistry.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Business microservice for the CIB seven React POC.
 *
 * <p>Owns every {@code /api/**} surface that used to live inside the engine module: owner
 * confirmations, founder signatures, state-fee payments and document storage. The registries are
 * not here: the domain registry (PostgREST) serves them. The engine (cib7 module) is reached
 * exclusively through {@code /engine-rest} — see {@link
 * com.openregistry.backend.engine.EngineClient} — so the engine stays a clean CIB seven
 * distribution of plugins and connectors with no business code.
 */
@SpringBootApplication
public class BackendApplication {

  public static void main(String[] args) {
    SpringApplication.run(BackendApplication.class, args);
  }
}
