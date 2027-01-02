package com.openregistry.backend.notifications;

import static com.openregistry.backend.notifications.Notifications.CERTIFICATE_ISSUED;
import static com.openregistry.backend.notifications.Notifications.PAYMENT_DUE;
import static com.openregistry.backend.notifications.Notifications.SENT_BACK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.openregistry.backend.casehistory.CaseFixtures;
import com.openregistry.backend.casehistory.CaseHistoryIngest;
import com.openregistry.backend.casehistory.CaseHistoryRepository;
import com.openregistry.backend.engine.EngineClient;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Which events become a notification, once each, and how long it is kept. */
@SpringBootTest
class NotificationsTest {

  private static final Instant T0 = Instant.parse("2026-12-01T08:00:00Z");

  @Autowired Notifications notifications;
  @Autowired CaseHistoryIngest caseHistoryIngest;
  @Autowired CaseHistoryRepository caseHistoryRepository;
  @Autowired ObjectMapper objectMapper;
  @Autowired JdbcTemplate jdbcTemplate;
  @Autowired TransactionTemplate transactionTemplate;
  @MockitoBean EngineClient engineClient;

  private final String bart = "bart-" + UUID.randomUUID();
  private final String pi = "pi-" + UUID.randomUUID();
  private CaseFixtures.Case bartsCase;

  @BeforeEach
  void newCase() {
    bartsCase = new CaseFixtures(caseHistoryIngest, objectMapper).start(pi, "svc", bart, T0);
  }

  @Test
  void aRepeatedInsertGivesOneRowAndLeavesTheTransactionUsable() {
    bartsCase.apply();
    transactionTemplate.executeWithoutResult(
        status -> {
          assertThat(notifications.add(pi, CERTIFICATE_ISSUED, "doc-1")).isTrue();
          assertThat(notifications.add(pi, CERTIFICATE_ISSUED, "doc-1")).isFalse();
          assertThat(notifications.add(pi, SENT_BACK, "step-1")).isTrue();
        });

    assertThat(kinds()).containsExactlyInAnyOrder(CERTIFICATE_ISSUED, SENT_BACK);
  }

  @Test
  void aParallelInsertGivesOneRowAndLeavesBothTransactionsUsable() throws Exception {
    bartsCase.apply();
    CountDownLatch bothInTransaction = new CountDownLatch(2);
    try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
      List<Future<Boolean>> results =
          List.of("one", "two").stream()
              .map(
                  own ->
                      pool.submit(
                          () ->
                              transactionTemplate.execute(
                                  status -> {
                                    bothInTransaction.countDown();
                                    awaitQuietly(bothInTransaction);
                                    boolean first = notifications.add(pi, SENT_BACK, "step-1");
                                    notifications.add(pi, PAYMENT_DUE, own);
                                    return first;
                                  })))
              .toList();
      assertThat(List.of(results.get(0).get(), results.get(1).get()))
          .containsExactlyInAnyOrder(true, false);
    }
    assertThat(kinds()).containsExactlyInAnyOrder(SENT_BACK, PAYMENT_DUE, PAYMENT_DUE);
  }

  @Test
  void theFirstFormNotifiesNobody() {
    bartsCase
        .data("sendBackReason", "\"\"")
        .openUser("form-1", "Task_Submit", "form", null, bart)
        .apply();

    assertThat(kinds()).isEmpty();
  }

  @Test
  void aReviewersSendBackNotifiesTheApplicantUntilTheyAnswer() {
    sendBackByReviewer("1");
    bartsCase.apply();
    assertThat(page().items())
        .extracting(NotificationItem::kind, NotificationItem::processInstanceId)
        .containsExactly(tuple(SENT_BACK, pi));
    assertThat(page().unread()).isEqualTo(1);

    bartsCase.data("sendBackReason", "\"\"").complete("fix-1", bart, null).apply();

    assertThat(page().unread()).isZero();
    assertThat(page().items()).extracting(NotificationItem::read).containsExactly(true);
  }

  @Test
  void aReviewStepOpenedWithAnOldReasonIsNotASendBack() {
    bartsCase
        .data("sendBackReason", "\"Insurance missing\"")
        .openUser("review", "Task_Review", "review", "civil-servant", null)
        .openUser("own-review", "Task_Review", "review", "civil-servant", "homer")
        .apply();

    assertThat(kinds()).isEmpty();
  }

  @Test
  void aCoSignersRejectionIsTheSameKind() {
    bartsCase
        .openWait("sign", "ReceiveTask_OwnerConfirmation")
        .data("sendBackReason", "\"Owner rejected the application: wrong VIN\"")
        .complete("sign", null, null)
        .openUser("fix", "Task_Submit", "form", null, bart)
        .apply();

    assertThat(kinds()).containsExactly(SENT_BACK);
  }

  @Test
  void aSecondSendBackIsASecondNotification() {
    sendBackByReviewer("1");
    bartsCase.data("sendBackReason", "\"\"").complete("fix-1", bart, null);
    sendBackByReviewer("2");
    bartsCase.apply();

    assertThat(kinds()).containsExactly(SENT_BACK, SENT_BACK);
    assertThat(page().unread()).isEqualTo(1);
  }

  @Test
  void aFiledCertificateNotifiesOnceHoweverOftenItsEventArrives() {
    bartsCase.data("certificateDocumentId", "\"doc-1\"").apply();
    bartsCase.apply();
    bartsCase.data("certificateDocumentId", "\"doc-1\"").apply();

    assertThat(kinds()).containsExactly(CERTIFICATE_ISSUED);
    assertThat(
            jdbcTemplate.queryForList(
                "select source_id from notifications where process_instance_id = ?",
                String.class,
                pi))
        .containsExactly("doc-1");
  }

  @Test
  void noOtherVariableOrEmptyIdNotifiesOfACertificate() {
    bartsCase
        .data("certificateDocumentId", "null")
        .data("certificateNumber", "\"C-1\"")
        .data("invoiceDocumentId", "\"doc-2\"")
        .apply();

    assertThat(kinds()).isEmpty();
  }

  @Test
  void aPaymentIsDueWhileTheCaseWaitsForIt() {
    bartsCase.openWait("pay", "Task_WaitForPayment").apply();
    assertThat(kinds()).containsExactly(PAYMENT_DUE);
    assertThat(page().unread()).isEqualTo(1);

    bartsCase.complete("pay", null, null).apply();
    assertThat(page().unread()).isZero();
    assertThat(kinds()).containsExactly(PAYMENT_DUE);
  }

  @Test
  void aCancelledStepAsksForNothingEither() {
    bartsCase.openWait("pay", "Task_WaitForPayment").apply();
    assertThat(page().unread()).isEqualTo(1);

    bartsCase.cancel("pay").end("cancelled", null).apply();

    assertThat(page().unread()).isZero();
  }

  @Test
  void anotherWaitStepNotifiesNobody() {
    bartsCase.openWait("wait", "Task_WaitSendToProcess").apply();
    assertThat(kinds()).isEmpty();
  }

  @Test
  void aRepeatedBatchAddsNothing() {
    sendBackByReviewer("1");
    bartsCase.openWait("pay", "Task_WaitForPayment").apply();
    assertThat(kinds()).hasSize(2);

    bartsCase.apply();

    assertThat(kinds()).hasSize(2);
  }

  @Test
  void anAssistedCaseTakesItsNotificationsAlongToTheAccount() {
    String person = "person:" + UUID.randomUUID();
    String assisted = "pi-" + UUID.randomUUID();
    new CaseFixtures(caseHistoryIngest, objectMapper)
        .start(assisted, "svc", "service-account", T0)
        .data("onBehalfOf", "\"" + person + "\"")
        .data("assistedBy", "\"homer\"")
        .data("sendBackReason", "\"Insurance missing\"")
        .openUser("fix", "Task_Submit", "form", "civil-servant", person)
        .apply();
    assertThat(page().items()).isEmpty();
    assertThat(notifications.of("homer", assisted, false, 0, 20).items()).isEmpty();

    transactionTemplate.executeWithoutResult(
        status -> caseHistoryRepository.lockById(assisted).orElseThrow().linkTo(bart));

    assertThat(page().items())
        .extracting(NotificationItem::kind, NotificationItem::processInstanceId)
        .containsExactly(tuple(SENT_BACK, assisted));
  }

  @Test
  void aNotificationIsKeptForNinetyDaysAndNothingElseIsDeletedWithIt() {
    bartsCase.apply();
    notifications.add(pi, CERTIFICATE_ISSUED, "old");
    notifications.add(pi, SENT_BACK, "young");
    age("old", 91);
    age("young", 89);

    assertThat(kinds()).containsExactly(SENT_BACK);
    assertThat(page().total()).isEqualTo(1);
    assertThat(page().unread()).isEqualTo(1);
    assertThat(rows()).isEqualTo(2);

    notifications.deleteOld();

    assertThat(rows()).isEqualTo(1);
    assertThat(kinds()).containsExactly(SENT_BACK);
    assertThat(caseHistoryRepository.findById(pi)).isPresent();
  }

  private void sendBackByReviewer(String round) {
    bartsCase
        .openUser("review-" + round, "Task_Review", "review", "civil-servant", null)
        .data("sendBackReason", "\"Insurance missing\"")
        .complete("review-" + round, "homer", "sendback")
        .openUser("fix-" + round, "Task_Submit", "form", null, bart);
  }

  private Notifications.NotificationPage page() {
    return notifications.of(bart, null, false, 0, 20);
  }

  private List<String> kinds() {
    return page().items().stream().map(NotificationItem::kind).toList();
  }

  private void age(String source, int days) {
    int aged =
        jdbcTemplate.update(
            "update notifications set created_at = ? where process_instance_id = ?"
                + " and source_id = ?",
            Timestamp.from(Instant.now().minus(Duration.ofDays(days))),
            pi,
            source);
    assertThat(aged).isEqualTo(1);
  }

  private int rows() {
    return jdbcTemplate.queryForObject(
        "select count(*) from notifications where process_instance_id = ?", Integer.class, pi);
  }

  private static void awaitQuietly(CountDownLatch latch) {
    try {
      latch.await(5, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
