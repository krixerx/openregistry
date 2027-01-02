package com.openregistry.backend.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.casehistory.CaseBusyException;
import com.openregistry.backend.casehistory.CaseFixtures;
import com.openregistry.backend.casehistory.CaseHistoryIngest;
import com.openregistry.backend.casehistory.CaseLock;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.engine.EngineClient.ProcessInstanceRef;
import com.openregistry.backend.links.TestLinks;
import com.openregistry.backend.payment.mockprovider.CallbackSender;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.HttpServerErrorException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Only a callback signed by the provider, for the amount the server computed, makes a case paid
 * (docs/security.md rule 4). The test delivers the callback itself.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(
    properties = {
      "app.links.secret=" + TestLinks.SECRET,
      "app.payment.provider-secret=" + PaymentFlowTest.PROVIDER_SECRET
    })
class PaymentFlowTest {

  static final String PROVIDER_SECRET = "test-provider-secret";
  private static final String PI = "pi-pay-flow";
  private static final String CALLBACK = "/api/public/payments/callback";

  @Autowired MockMvc mockMvc;
  @Autowired PaymentSessionRepository paymentSessionRepository;
  @MockitoBean EngineClient engineClient;
  @Autowired CaseHistoryIngest caseHistoryIngest;
  @MockitoBean CallbackSender callbackSender;
  @MockitoSpyBean CaseLock caseLock;

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final AtomicReference<byte[]> sentBody = new AtomicReference<>();
  private final AtomicReference<String> sentSignature = new AtomicReference<>();

  @BeforeEach
  void setUp() {
    paymentSessionRepository.deleteAll();
    when(engineClient.findActiveById(PI))
        .thenReturn(new ProcessInstanceRef(PI, "vehicleRegistration"));
    when(engineClient.getRawVariable(PI, "price")).thenReturn(12_000);
    when(engineClient.waitsForMessage(PI, "PaymentReceived")).thenReturn(true);
    when(engineClient.correlateMessage(anyString(), anyString(), anyMap(), anyMap()))
        .thenReturn(true);
    when(callbackSender.send(any(), anyString()))
        .thenAnswer(
            inv -> {
              sentBody.set(inv.getArgument(0));
              sentSignature.set(inv.getArgument(1));
              return true;
            });
  }

  private static String payToken(String pi) {
    return TestLinks.mint(pi, "applicant", "payment", 0);
  }

  private String checkout() throws Exception {
    String body =
        mockMvc
            .perform(post("/api/public/payments/{token}/checkout", payToken(PI)))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode response = objectMapper.readTree(body);
    assertThat(response.path("redirectUrl").asText())
        .isEqualTo("/mock-bank/" + response.path("sessionId").asText());
    return response.path("sessionId").asText();
  }

  private static String sign(String secret, byte[] body) throws Exception {
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    return HexFormat.of().formatHex(mac.doFinal(body));
  }

  private org.springframework.test.web.servlet.ResultActions deliver(byte[] body, String signature)
      throws Exception {
    return mockMvc.perform(
        post(CALLBACK)
            .contentType(MediaType.APPLICATION_JSON)
            .header(PaymentCallbackController.SIGNATURE_HEADER, signature)
            .content(body));
  }

  @Test
  void statusShowsTheBillWithoutPersonalData() throws Exception {
    when(engineClient.getStringVariable(anyString(), anyString())).thenReturn("SECRET-PERSONAL");

    String body =
        mockMvc
            .perform(get("/api/public/payments/{token}", payToken(PI)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.amount").value(75.0))
            .andExpect(jsonPath("$.currency").value("EUR"))
            .andExpect(jsonPath("$.recipient").value("Transpordiamet"))
            .andExpect(jsonPath("$.status").value("pending"))
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertThat(body).doesNotContain("SECRET-PERSONAL").doesNotContain(PI);
  }

  @Test
  void forgedOrWrongPurposeTokenIs404() throws Exception {
    String forged = TestLinks.mint("not-the-secret", PI, "applicant", "payment", 0, 4_102_444_800L);
    mockMvc
        .perform(get("/api/public/payments/{token}", forged))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("unknown_link"))
        .andExpect(jsonPath("$.message").value("This payment link is unknown or has expired."));
    mockMvc
        .perform(post("/api/public/payments/{token}/checkout", forged))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("unknown_link"));
    mockMvc
        .perform(get("/api/public/payments/{token}", TestLinks.mint(PI, "applicant", "owner", 0)))
        .andExpect(status().isNotFound());
  }

  @Test
  void oldConfirmEndpointIsGone() throws Exception {
    mockMvc
        .perform(post("/api/public/payments/{piId}/confirm", PI))
        .andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(404, 405));
    verify(engineClient, never())
        .correlateMessage(eq("PaymentReceived"), anyString(), any(), any());
  }

  @Test
  void signedCallbackMarksPaidAndCorrelatesOnce() throws Exception {
    String sessionId = checkout();
    mockMvc
        .perform(post("/api/public/mock-provider/sessions/{id}/pay", sessionId))
        .andExpect(status().isOk());

    assertThat(sentSignature.get()).isEqualTo(sign(PROVIDER_SECRET, sentBody.get()));
    deliver(sentBody.get(), sentSignature.get())
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("PAID"));
    deliver(sentBody.get(), sentSignature.get()).andExpect(status().isOk());

    verify(engineClient, times(1))
        .correlateMessage(
            eq("PaymentReceived"),
            eq(PI),
            eq(Map.of()),
            eq(
                Map.of(
                    "paymentReceived",
                    true,
                    "paymentReference",
                    PaymentController.reference(PI),
                    "paidAmount",
                    75.0)));
    assertThat(paymentSessionRepository.findById(sessionId).orElseThrow().getStatus())
        .isEqualTo(PaymentSession.Status.PAID);

    mockMvc
        .perform(get("/api/public/payments/{token}", payToken(PI)))
        .andExpect(jsonPath("$.status").value("paid"));
    mockMvc
        .perform(post("/api/public/payments/{token}/checkout", payToken(PI)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("already_paid"));
  }

  @Test
  void badSignatureIs401AndNothingIsCorrelated() throws Exception {
    String sessionId = checkout();
    byte[] body = callbackBody(sessionId, PaymentController.reference(PI), "75.00", "PAID");

    deliver(body, sign("not-the-provider-secret", body))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("invalid_signature"));
    deliver(body, "zz-not-hex").andExpect(status().isUnauthorized());
    mockMvc
        .perform(post(CALLBACK).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isUnauthorized());

    verify(engineClient, never())
        .correlateMessage(eq("PaymentReceived"), anyString(), any(), any());
    assertThat(paymentSessionRepository.findById(sessionId).orElseThrow().getStatus())
        .isEqualTo(PaymentSession.Status.PENDING);
  }

  @Test
  void wrongAmountOrCurrencyIsRejected() throws Exception {
    String sessionId = checkout();
    String ref = PaymentController.reference(PI);

    byte[] cheap = callbackBody(sessionId, ref, "0.01", "PAID");
    deliver(cheap, sign(PROVIDER_SECRET, cheap))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("amount_mismatch"));

    byte[] usd =
        ("{\"sessionId\":\""
                + sessionId
                + "\",\"reference\":\""
                + ref
                + "\",\"amount\":\"75.00\",\"currency\":\"USD\",\"status\":\"PAID\"}")
            .getBytes(StandardCharsets.UTF_8);
    deliver(usd, sign(PROVIDER_SECRET, usd)).andExpect(status().isBadRequest());

    verify(engineClient, never())
        .correlateMessage(eq("PaymentReceived"), anyString(), any(), any());
    assertThat(paymentSessionRepository.findById(sessionId).orElseThrow().getStatus())
        .isEqualTo(PaymentSession.Status.PENDING);
  }

  @Test
  void cancelledPaymentIsNotPaid() throws Exception {
    String sessionId = checkout();
    mockMvc
        .perform(post("/api/public/mock-provider/sessions/{id}/cancel", sessionId))
        .andExpect(status().isOk());
    deliver(sentBody.get(), sentSignature.get()).andExpect(status().isOk());

    assertThat(paymentSessionRepository.findById(sessionId).orElseThrow().getStatus())
        .isEqualTo(PaymentSession.Status.CANCELLED);
    verify(engineClient, never())
        .correlateMessage(eq("PaymentReceived"), anyString(), any(), any());
    mockMvc
        .perform(get("/api/public/payments/{token}", payToken(PI)))
        .andExpect(jsonPath("$.status").value("pending"));
  }

  @Test
  void unknownProviderSessionIs404() throws Exception {
    mockMvc
        .perform(get("/api/public/mock-provider/sessions/{id}", "no-such-session"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("unknown_session"));
    deliver(
            callbackBody("no-such-session", "ref", "75.00", "PAID"),
            sign(PROVIDER_SECRET, callbackBody("no-such-session", "ref", "75.00", "PAID")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("unknown_session"));
  }

  @Test
  void refusedCallbackIsABadGatewayOnTheBankPage() throws Exception {
    String sessionId = checkout();
    when(callbackSender.send(any(), anyString())).thenReturn(false);

    mockMvc
        .perform(post("/api/public/mock-provider/sessions/{id}/pay", sessionId))
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.code").value("callback_failed"));
  }

  @Test
  void paidCallbackForACancelledSessionIsRefused() throws Exception {
    String sessionId = checkout();
    mockMvc
        .perform(post("/api/public/mock-provider/sessions/{id}/cancel", sessionId))
        .andExpect(status().isOk());
    deliver(sentBody.get(), sentSignature.get()).andExpect(status().isOk());

    byte[] paid = callbackBody(sessionId, PaymentController.reference(PI), "75.00", "PAID");
    deliver(paid, sign(PROVIDER_SECRET, paid))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("not_pending"));
    verify(engineClient, never())
        .correlateMessage(eq("PaymentReceived"), anyString(), any(), any());
  }

  @Test
  void tokenForAnotherCaseCannotPayThisOne() throws Exception {
    when(engineClient.findActiveById("pi-other")).thenReturn(null);

    mockMvc
        .perform(post("/api/public/payments/{token}/checkout", payToken("pi-other")))
        .andExpect(status().isNotFound());
    assertThat(paymentSessionRepository.count()).isZero();
  }

  @Test
  void aFeeThatIsNotDueYetCannotBePaid() throws Exception {
    when(engineClient.waitsForMessage(PI, "PaymentReceived")).thenReturn(false);
    when(engineClient.getRawVariable(PI, "price")).thenReturn(null);
    when(engineClient.getStringVariable(PI, "initiator")).thenReturn("bart");

    mockMvc
        .perform(
            get("/api/cases/{pi}/payment-link", PI)
                .with(jwt().jwt(j -> j.claim("preferred_username", "bart"))))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("No payable case found."));
    mockMvc
        .perform(post("/api/public/payments/{token}/checkout", payToken(PI)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("no_fee"));
    mockMvc
        .perform(get("/api/public/payments/{token}", payToken(PI)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("unknown_link"));
    assertThat(paymentSessionRepository.count()).isZero();
  }

  @Test
  void aFeeWhoseCallbackIsStillBeingStoredShowsAsPaid() throws Exception {
    when(engineClient.waitsForMessage(PI, "PaymentReceived")).thenReturn(false);
    when(engineClient.getBooleanVariable(PI, "paymentReceived")).thenReturn(true);

    mockMvc
        .perform(get("/api/public/payments/{token}", payToken(PI)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("paid"));
  }

  @Test
  void signedInStarterGetsAWorkingPaymentLinkOthersGet404() throws Exception {
    when(engineClient.getStringVariable(PI, "initiator")).thenReturn("bart");

    String body =
        mockMvc
            .perform(
                get("/api/cases/{pi}/payment-link", PI)
                    .with(jwt().jwt(j -> j.claim("preferred_username", "bart"))))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String path = objectMapper.readTree(body).path("path").asText();
    assertThat(path).startsWith("/pay/");
    mockMvc
        .perform(get("/api/public/payments/{token}", path.substring("/pay/".length())))
        .andExpect(status().isOk());

    mockMvc
        .perform(
            get("/api/cases/{pi}/payment-link", PI)
                .with(jwt().jwt(j -> j.claim("preferred_username", "homer"))))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
    mockMvc.perform(get("/api/cases/{pi}/payment-link", PI)).andExpect(status().isUnauthorized());
  }

  @Test
  void parallelCheckoutsShareOneSession() throws Exception {
    String pi = "pi-" + UUID.randomUUID();
    new CaseFixtures(caseHistoryIngest, objectMapper)
        .start(pi, "vehicleRegistration", "bart", Instant.parse("2026-12-01T10:00:00Z"))
        .apply();
    when(engineClient.findActiveById(pi))
        .thenReturn(new ProcessInstanceRef(pi, "vehicleRegistration"));
    when(engineClient.getRawVariable(pi, "price")).thenReturn(12_000);
    CyclicBarrier allHaveReadTheCase = new CyclicBarrier(4);
    when(engineClient.waitsForMessage(pi, "PaymentReceived"))
        .thenAnswer(
            inv -> {
              allHaveReadTheCase.await(10, TimeUnit.SECONDS);
              return true;
            });

    List<Future<Integer>> answers = new ArrayList<>();
    try (ExecutorService threads = Executors.newFixedThreadPool(4)) {
      for (int i = 0; i < 4; i++) {
        answers.add(
            threads.submit(
                () ->
                    mockMvc
                        .perform(post("/api/public/payments/{token}/checkout", payToken(pi)))
                        .andReturn()
                        .getResponse()
                        .getStatus()));
      }
    }
    for (Future<Integer> answer : answers) {
      assertThat(answer.get()).isEqualTo(200);
    }

    assertThat(paymentSessionRepository.findAll())
        .extracting(PaymentSession::getProcessInstanceId)
        .containsExactly(pi);
  }

  @Test
  void checkoutAsksTheEngineOutsideATransaction() throws Exception {
    List<Boolean> inTransaction = new ArrayList<>();
    when(engineClient.findActiveById(PI))
        .thenAnswer(
            inv -> {
              inTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
              return new ProcessInstanceRef(PI, "vehicleRegistration");
            });

    checkout();

    assertThat(inTransaction).isNotEmpty().containsOnly(false);
  }

  @Test
  void aCallbackTheEngineFailsOnCanBeRepeated() throws Exception {
    String sessionId = checkout();
    byte[] paid = callbackBody(sessionId, PaymentController.reference(PI), "75.00", "PAID");
    when(engineClient.correlateMessage(anyString(), anyString(), anyMap(), anyMap()))
        .thenThrow(HttpServerErrorException.class)
        .thenReturn(true);

    deliver(paid, sign(PROVIDER_SECRET, paid)).andExpect(status().isInternalServerError());
    assertThat(paymentSessionRepository.findById(sessionId).orElseThrow().getStatus())
        .isEqualTo(PaymentSession.Status.PENDING);

    deliver(paid, sign(PROVIDER_SECRET, paid))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("PAID"));
    assertThat(paymentSessionRepository.findById(sessionId).orElseThrow().getStatus())
        .isEqualTo(PaymentSession.Status.PAID);
  }

  @Test
  void aCallbackIsRefusedWhileTooManyCasesAreLocked() throws Exception {
    String sessionId = checkout();
    byte[] paid = callbackBody(sessionId, PaymentController.reference(PI), "75.00", "PAID");
    doThrow(new CaseBusyException()).when(caseLock).hold(eq(PI), any());

    deliver(paid, sign(PROVIDER_SECRET, paid))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("case_busy"));
    verify(engineClient, never()).correlateMessage(anyString(), anyString(), any(), any());
  }

  private static byte[] callbackBody(
      String sessionId, String reference, String amount, String outcome) {
    return ("{\"sessionId\":\""
            + sessionId
            + "\",\"reference\":\""
            + reference
            + "\",\"amount\":\""
            + amount
            + "\",\"currency\":\"EUR\",\"status\":\""
            + outcome
            + "\"}")
        .getBytes(StandardCharsets.UTF_8);
  }
}
