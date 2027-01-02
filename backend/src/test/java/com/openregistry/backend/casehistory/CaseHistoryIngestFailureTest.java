package com.openregistry.backend.casehistory;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** A storage failure must be an error status, or the engine would drop the events. */
@WebMvcTest(controllers = CaseHistoryIngestController.class)
@AutoConfigureMockMvc(addFilters = false)
class CaseHistoryIngestFailureTest {

  @Autowired MockMvc mockMvc;
  @MockitoBean CaseHistoryIngest caseHistoryIngest;

  @Test
  void aDatabaseFailureAnswers500() throws Exception {
    when(caseHistoryIngest.apply(any()))
        .thenThrow(new DataAccessResourceFailureException("db down"));

    mockMvc
        .perform(
            post("/api/internal/case-history/events")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"processInstanceId":"pi-1","events":[{"eventId":"e","seq":1,
                    "occurredAt":"2026-12-05T10:00:00Z","type":"case-started",
                    "serviceKey":"vehicleRegistration","startedBy":"bart"}]}
                    """))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.code").value("internal_error"))
        .andExpect(jsonPath("$.message").value("Something went wrong on the server."));
  }
}
