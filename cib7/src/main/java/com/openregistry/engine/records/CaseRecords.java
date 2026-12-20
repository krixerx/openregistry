package com.openregistry.engine.records;

import com.openregistry.engine.policy.VariablePolicy;
import com.openregistry.engine.policy.VariablePolicyRegistry;
import java.util.Map;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.VariableScope;
import org.cibseven.connect.Connectors;
import org.cibseven.connect.httpclient.HttpConnector;
import org.cibseven.connect.httpclient.HttpResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * The bean {@code records}: the calling case's own case record, for payload templates and
 * documents. It takes an execution, never a key, and reads through the http-connector.
 */
@Component("records")
public class CaseRecords implements RecordSource {

  private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};

  private final VariablePolicyRegistry policies;
  private final String registryBaseUrl;
  private final ObjectMapper json = new ObjectMapper();

  public CaseRecords(
      VariablePolicyRegistry policies, @Qualifier("registryBaseUrl") String registryBaseUrl) {
    this.policies = policies;
    this.registryBaseUrl = registryBaseUrl;
  }

  /**
   * The case record as a map of its camelCase fields (lists as lists of maps). Fails, and so makes
   * the calling task an incident, when the service has no case record, the case has none or the
   * registry does not answer: a document rendered without its application would be wrong.
   */
  @Override
  public Map<String, Object> get(VariableScope execution) {
    if (!(execution instanceof DelegateExecution delegate)) {
      throw new IllegalArgumentException("records.get needs the calling execution");
    }
    String processKey =
        delegate
            .getProcessEngineServices()
            .getRepositoryService()
            .getProcessDefinition(delegate.getProcessDefinitionId())
            .getKey();
    String entity = policies.forProcess(processKey).map(VariablePolicy::record).orElse(null);
    if (entity == null) {
      throw new IllegalStateException("Process " + processKey + " has no case record");
    }
    HttpConnector http = Connectors.getConnector(Connectors.HTTP_CONNECTOR_ID);
    String body = json.writeValueAsString(Map.of("case_id", delegate.getProcessInstanceId()));
    HttpResponse response =
        http.createRequest()
            .url(registryBaseUrl + "/rpc/get_" + entity.replace('-', '_'))
            .post()
            .contentType("application/json")
            .header("Accept", "application/json")
            .payload(body)
            .execute();
    try {
      int status = response.getStatusCode();
      if (status != 200) {
        throw new IllegalStateException(
            "The case record of " + delegate.getProcessInstanceId() + " answered " + status);
      }
      return json.readValue(response.getResponse(), MAP);
    } finally {
      response.close();
    }
  }
}
