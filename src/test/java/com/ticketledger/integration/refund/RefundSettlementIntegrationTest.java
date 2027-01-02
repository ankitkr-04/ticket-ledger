package com.ticketledger.integration.refund;

import static com.ticketledger.support.RefundSteps.providerRefund;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.ticketledger.config.properties.AdminProperties;
import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.RefundSteps;
import com.ticketledger.support.StripeRefundList;
import com.ticketledger.support.StripeWebhooks;

/** The provider could not pay a customer back, so the owner has, and says so here. Nobody is paid twice. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
class RefundSettlementIntegrationTest {

    private static final int ROUNDS = 8;
    private static final Map<String, Object> BY_BANK = Map.of("how", "BANK_TRANSFER", "reference", "UTR 4711");
    private static final Map<String, Object> BY_BANK_UNDERSTOOD =
            Map.of("how", "BANK_TRANSFER", "reference", "UTR 4711", "understood", true);
    private static final Map<String, Object> WITH_DISPUTE = Map.of("how", "DISPUTE", "understoodDispute", true);
    private static final UUID ASKED = UUID.fromString("01937b5c-a111-7000-8000-0000000000a5");

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private RefundSteps steps;

    @Autowired
    private PaymentGateway gateway;

    @Autowired
    private RestTestClient client;

    @Autowired
    private Logins logins;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AdminProperties adminProperties;

    private String owner;

    @BeforeEach
    void createOwner() {
        jdbc.update("INSERT INTO users (email, password_hash, role) VALUES ('owner@x.io', 'unused', 'OWNER')");
        owner = logins.tokenOf("owner@x.io");
        steps.stripeHas();
    }

    @Test
    void settledRefundEndsTheBookingAndFreesTheSeat() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        doAnswer(call -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .as("no connection waits for the provider")
                            .isFalse();
                    return Optional.of(List.of());
                })
                .when(gateway)
                .findAllRefunds(any());

        Answer settled = settle(ticket, BY_BANK);

        assertThat(settled.status()).as("%s", settled.body()).isEqualTo(200);
        assertThat(settled.body().propertyNames()).containsExactlyInAnyOrder("refundId", "amount", "result");
        assertThat(settled.body().path("result").asString()).isEqualTo("SETTLED");
        assertThat(settled.body().at("/amount/amount").asString()).isEqualTo("250.00");
        assertIsSettled(ticket);
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
        assertThat(bookings.seatStatus(ticket)).isEqualTo("AVAILABLE");
        assertThat(bookings.ownerOfSeat(ticket)).isNull();
        assertThat(jdbc.queryForMap("""
                        SELECT u.email, l.status, l.details->>'how' AS how, l.details->>'reference' AS reference,
                               l.details->>'refundId' AS refund
                        FROM admin_audit_log l JOIN users u ON u.id = l.admin_user_id WHERE l.action = 'SETTLE_REFUND'
                        """))
                .containsEntry("email", "owner@x.io")
                .containsEntry("status", "COMPLETED")
                .containsEntry("how", "BANK_TRANSFER")
                .containsEntry("reference", "UTR 4711")
                .containsEntry("refund", steps.refundId(ticket).toString());
        assertThat(jdbc.queryForList("SELECT kind FROM mails WHERE kind <> 'NEW_LOGIN'", String.class))
                .containsExactly("MONEY_PAID_BACK");
        verify(gateway, never()).refund(any());

        assertRefused(settle(ticket, BY_BANK), 409, "REFUND_NOT_OPEN_FOR_SETTLING");
    }

    @Test
    void whoeverHasTheSeatNowKeepsIt() {
        Ticket late = needsPerson("REFUND_REQUIRED_MANUAL", "LATE_PAYMENT");
        jdbc.update("UPDATE booking_seats SET released_at = now() WHERE booking_id = ?", late.bookingId());
        Ticket next = bookings.sellSeatOf(late);

        assertThat(settle(late, Map.of("how", "CASH")).status()).isEqualTo(200);

        assertIsSettled(late);
        assertThat(bookings.bookingStatus(late)).isEqualTo("REFUNDED");
        assertThat(bookings.seatStatus(late)).isEqualTo("SOLD");
        assertThat(bookings.ownerOfSeat(late)).isEqualTo(next.bookingId());
    }

    @Test
    void settledSecondChargeLeavesTheTicketAlone() {
        Ticket ticket = needsPerson("CONFIRMED", "DUPLICATE_PAYMENT");

        assertThat(settle(ticket, BY_BANK).status()).isEqualTo(200);

        assertIsSettled(ticket);
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
        assertThat(bookings.ownerOfSeat(ticket)).isEqualTo(ticket.bookingId());
        assertThat(jdbc.queryForList("SELECT kind FROM mails WHERE kind <> 'NEW_LOGIN'", String.class))
                .containsExactly("SECOND_CHARGE_PAID_BACK");
    }

    @ParameterizedTest
    @ValueSource(strings = {"OPEN", "PENDING", "SUCCEEDED", "REFUSED"})
    void onlyARefundThatNeedsAPersonCanBeSettled(String status) {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        jdbc.update("UPDATE refunds SET status = ?", status);

        Answer answer = settle(ticket, BY_BANK);

        assertRefused(answer, 409, "REFUND_NOT_OPEN_FOR_SETTLING");
        assertThat(answer.body().at("/context/status").asString()).isEqualTo(status);
        assertThat(steps.status(ticket)).isEqualTo(status);
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_FAILED");
        verify(gateway, never()).findAllRefunds(any());
    }

    @Test
    void whatTheProviderHasPaidAfterAllIsNotSettled() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        steps.stripeHas(providerRefund("re_1", steps.refundId(ticket), ProviderRefundState.SUCCEEDED, "250.00"));

        Answer answer = settle(ticket, BY_BANK);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body().path("result").asString()).isEqualTo("ALREADY_PAID");
        assertThat(steps.column(ticket, "status || ' ' || provider_refund_id || ' ' || (settled_at IS NULL)"))
                .isEqualTo("SUCCEEDED re_1 true");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
        assertThat(bookings.text("SELECT provider_refund_id FROM payments WHERE id = ?", ticket.paymentId()))
                .isEqualTo("re_1");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM admin_audit_log WHERE action = 'SETTLE_REFUND'", Integer.class))
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"running", "a part is running", "unclear", "silent"})
    void withoutAClearAnswerNothingChanges(String provider) {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        switch (provider) {
            case "running" -> steps.stripeHas(providerRefund("re_1", null, ProviderRefundState.PENDING, "250.00"));
            case "a part is running" ->
                steps.stripeHas(
                        providerRefund("re_1", null, ProviderRefundState.SUCCEEDED, "100.00"),
                        providerRefund("re_2", null, ProviderRefundState.PENDING, "50.00"));
            case "unclear" -> doReturn(Optional.empty()).when(gateway).findAllRefunds(any());
            default -> when(gateway.findAllRefunds(any())).thenThrow(new IllegalStateException("no answer"));
        }
        String before = everythingAbout(ticket);

        assertRefused(settle(ticket, BY_BANK_UNDERSTOOD), 503, "PAYMENT_PROVIDER_UNAVAILABLE");

        assertThat(everythingAbout(ticket)).isEqualTo(before);
    }

    /** With the real adapter, because it decides what we get to see. */
    @Test
    void partThatWasPaidInTheDashboardIsNamedBeforeThePersonSettles() throws IOException {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        try (StripeRefundList stripe = new StripeRefundList()) {
            stripe.answersFor(gateway);
            stripe.has("re_failed failed 25000", "re_part succeeded 10000");
            String before = everythingAbout(ticket);

            Answer warned = settle(ticket, BY_BANK);

            assertRefused(warned, 409, "WARNING_NOT_CONFIRMED");
            assertThat(warned.body().at("/context/alreadyPaid/amount").asString())
                    .isEqualTo("100.00");
            assertThat(warned.body().at("/context/alreadyPaid/currency").asString())
                    .isEqualTo("INR");
            assertThat(warned.body().at("/context/rest/amount").asString()).isEqualTo("150.00");
            assertThat(warned.body().at("/context/warning").asString()).isNotBlank();
            assertThat(everythingAbout(ticket)).isEqualTo(before);

            Answer settled = settle(ticket, BY_BANK_UNDERSTOOD);

            assertThat(settled.body().path("result").asString()).isEqualTo("SETTLED");
            assertIsSettled(ticket);
        }
    }

    @Test
    void partsThatPayEverythingTogetherAreNotSettledByHand() throws IOException {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        try (StripeRefundList stripe = new StripeRefundList()) {
            stripe.answersFor(gateway);
            stripe.has("re_big succeeded 15000", "re_small succeeded 10000");

            assertThat(settle(ticket, BY_BANK).body().path("result").asString()).isEqualTo("ALREADY_PAID");
        }

        assertThat(steps.column(ticket, "status || ' ' || provider_refund_id || ' ' || (settled_at IS NULL)"))
                .isEqualTo("SUCCEEDED re_big true");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
        jdbc.update("DELETE FROM mails");

        steps.send(partial(ticket, "re_small", "failed", "10000"));
        assertThat(alerts()).singleElement().asString().contains("part");
        assertThat(steps.status(ticket)).isEqualTo("SUCCEEDED");
    }

    @Test
    void refundThatHasFailedAtTheProviderCanBeSettled() throws IOException {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        try (StripeRefundList stripe = new StripeRefundList()) {
            stripe.answersFor(gateway);
            stripe.has("re_failed failed 25000", "re_canceled canceled 25000");

            assertThat(settle(ticket, BY_BANK).body().path("result").asString()).isEqualTo("SETTLED");
        }

        assertIsSettled(ticket);
    }

    /** The list is older than the message, so the money may be on its way back to us. */
    @Test
    void listThatContradictsAMessageAboutAFailureProvesNothing() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        doAnswer(call -> {
                    steps.report(ticket, "re_1", null, "failed");
                    return Optional.of(List.of(providerRefund("re_1", null, ProviderRefundState.SUCCEEDED, "250.00")));
                })
                .when(gateway)
                .findAllRefunds(any());

        assertRefused(settle(ticket, BY_BANK), 503, "PAYMENT_PROVIDER_UNAVAILABLE");

        assertThat(steps.status(ticket)).isEqualTo("NEEDS_PERSON");
    }

    @Test
    void messageAboutAPartOfWhatWeOweReachesAPerson() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");

        steps.send(partial(ticket, "re_part", "succeeded", "10000"));

        assertThat(alerts()).singleElement().asString().contains("part");
        assertThat(bookings.text("SELECT body FROM mails WHERE kind = 'ADMIN_ALERT'"))
                .contains("re_part", "100.00", "250.00");
        assertThat(steps.status(ticket)).isEqualTo("NEEDS_PERSON");
    }

    @Test
    void namedRefundThatPaysTooLittleIsReported() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        settle(ticket, Map.of("how", "PROVIDER_DASHBOARD", "reference", "re_by_hand"));
        jdbc.update("DELETE FROM mails");

        steps.send(partial(ticket, "re_by_hand", "succeeded", "10000"));

        assertThat(alerts()).singleElement().asString().contains("too little");
        assertThat(bookings.text("SELECT body FROM mails")).contains("re_by_hand", "150.00 INR are missing");
        assertIsSettled(ticket);
    }

    /** Only the owner can settle, so nobody else has to act. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void alertsGoToWhoeverCanSettle(boolean adminIsDeleted) {
        bookings.createAdmin(ASKED, "asked@x.io");
        Ticket ticket = bookings.ticket();
        steps.stripeIsUnclear();
        steps.refund(ticket, UUID.randomUUID().toString(), RefundSteps.REASON, "asked@x.io");
        jdbc.update("UPDATE showtimes SET status = 'CANCELLED', cancelled_at = now(), cancel_reason = 'OTHER'");
        if (adminIsDeleted) {
            jdbc.update("UPDATE users SET deleted_at = now() WHERE id = ?", ASKED);
        }

        steps.stripeRefuses();
        steps.runJobWhenDue();
        assertThat(steps.status(ticket)).isEqualTo("NEEDS_PERSON");
        steps.report(ticket, "re_hand", null, "failed");
        steps.send(partial(ticket, "re_part", "succeeded", "10000"));
        settle(ticket, BY_BANK);
        assertIsSettled(ticket);
        steps.report(ticket, "re_late", null, "succeeded");

        assertThat(jdbc.queryForList("SELECT recipient FROM mails WHERE kind = 'ADMIN_ALERT'", String.class))
                .hasSize(4)
                .containsOnly(adminProperties.alertEmail());
    }

    /** The provider's message comes after we have asked and before we save. */
    @Test
    void messageThatComesInBetweenWins() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        doAnswer(call -> {
                    steps.report(ticket, "re_1", steps.refundId(ticket), "succeeded");
                    return Optional.of(List.of());
                })
                .when(gateway)
                .findAllRefunds(any());

        assertRefused(settle(ticket, BY_BANK), 409, "REFUND_NOT_OPEN_FOR_SETTLING");

        assertThat(steps.column(ticket, "status || ' ' || (settled_at IS NULL)"))
                .isEqualTo("SUCCEEDED true");
    }

    @Test
    void twoOwnersAtOnceSettleOnce() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
            Callable<Integer> settle = () -> settle(ticket, BY_BANK).status();

            assertThat(AtOnce.run(List.of(settle, settle))).containsExactlyInAnyOrder(200, 409);

            assertIsSettled(ticket);
        }
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM admin_audit_log WHERE action = 'SETTLE_REFUND'", Integer.class))
                .isEqualTo(ROUNDS);
    }

    @ParameterizedTest
    @CsvSource({
        "succeeded, 25000, may be paid twice",
        "pending, 25000, may be paid twice",
        "succeeded, 100, may be paid twice",
        "failed, 25000, failed at the provider after"
    })
    void laterMessageOfTheProviderReachesAPersonAndChangesNothing(String status, String amount, String subject) {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        settle(ticket, BY_BANK);
        jdbc.update("DELETE FROM mails");

        steps.send(StripeWebhooks.refundPayload(
                        "refund.updated", "re_late", steps.refundId(ticket), ticket.transactionId(), status)
                .replace("25000", amount));

        assertThat(jdbc.queryForList("SELECT subject FROM mails WHERE kind = 'ADMIN_ALERT'", String.class))
                .singleElement()
                .asString()
                .contains(subject);
        assertThat(bookings.text("SELECT body FROM mails")).contains("re_late", "UTR 4711");
        assertIsSettled(ticket);
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
    }

    @Test
    void messageAboutTheRefundThatThePersonMadeThereIsNoSurprise() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        settle(ticket, Map.of("how", "PROVIDER_DASHBOARD", "reference", " re_by_hand "));
        assertThat(steps.column(ticket, "settled_reference")).isEqualTo("re_by_hand");
        assertThat(jdbc.queryForList("SELECT l::text FROM admin_audit_log l", String.class))
                .as("admins of the cinema read it")
                .singleElement()
                .asString()
                .contains("PROVIDER_DASHBOARD")
                .doesNotContain("re_by_hand");
        jdbc.update("DELETE FROM mails");

        steps.report(ticket, "re_by_hand", null, "succeeded");
        assertThat(jdbc.queryForList("SELECT kind FROM mails", String.class)).isEmpty();

        steps.report(ticket, "re_by_hand", null, "failed");
        assertThat(jdbc.queryForList("SELECT kind FROM mails", String.class)).containsExactly("ADMIN_ALERT");
    }

    @Test
    void openDisputeMustBeUnderstoodBeforeSomebodyPaysByHand() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        steps.dispute(ticket, "under_review");
        String before = everythingAbout(ticket);

        Answer warned = settle(ticket, BY_BANK);

        assertRefused(warned, 409, "WARNING_NOT_CONFIRMED");
        assertThat(warned.body().at("/context/warning").asString())
                .contains("dp_1 over 250.00 INR is open", "Do not pay by hand");
        assertThat(everythingAbout(ticket)).isEqualTo(before);

        assertThat(settle(ticket, Map.of("how", "BANK_TRANSFER", "reference", "UTR 4711", "understoodDispute", true))
                        .status())
                .isEqualTo(200);
        assertIsSettled(ticket);
    }

    /** The customer has the money, so the refund must end, and nobody may say that we have paid. */
    @Test
    void refundIsClosedWithTheLostDisputeAndTheCustomerReadsTheTruth() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        steps.dispute(ticket, "lost");
        jdbc.update("DELETE FROM mails");

        Answer warned = settle(ticket, Map.of("how", "DISPUTE", "reference", "dp_1"));
        assertRefused(warned, 409, "WARNING_NOT_CONFIRMED");
        assertThat(warned.body().at("/context/warning").asString()).contains("is lost", "Do not pay it a second time");
        assertThat(settle(ticket, Map.of("how", "DISPUTE", "reference", "dp_1", "understoodDispute", true))
                        .status())
                .isEqualTo(200);

        assertIsSettled(ticket);
        assertThat(steps.column(ticket, "settled_how")).isEqualTo("DISPUTE");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
        assertThat(bookings.seatStatus(ticket)).isEqualTo("AVAILABLE");
        assertThat(jdbc.queryForList("SELECT kind FROM mails", String.class))
                .containsExactly("MONEY_BACK_THROUGH_BANK");
        assertThat(bookings.text("SELECT subject || ' ' || body FROM mails"))
                .contains("You have your money back through your bank", "no valid ticket")
                .doesNotContain("We have paid", "250.00", "dp_1");
        assertThat(jdbc.queryForList("SELECT l::text FROM admin_audit_log l", String.class))
                .as("admins of the cinema read it")
                .singleElement()
                .asString()
                .contains("DISPUTE")
                .doesNotContain("dp_1");

        jdbc.update("DELETE FROM mails");
        jdbc.update("UPDATE disputes SET reported_at = reported_at - interval '1 hour'");
        steps.dispute(ticket, "won");
        assertThat(bookings.text("SELECT body FROM mails")).contains("Still owed: 250.00 INR");
    }

    /** The bank has paid only a part, and wants more. */
    @Test
    void everyDisputeOfThePaymentIsNamedWithItsAmount() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        steps.dispute(ticket, "won");
        Map.of("dp_2", "lost", "dp_3", "needs_response")
                .forEach((id, status) -> steps.send(StripeWebhooks.disputePayload(
                                "charge.dispute.created", id, ticket.transactionId(), status, Instant.now(), null)
                        .replace("25000", "10000")));

        Answer warned = settle(ticket, BY_BANK);

        assertThat(warned.body().at("/context/warning").asString())
                .contains("dp_2 over 100.00 INR is lost", "Not paid yet: 150.00 INR", "dp_3 over 100.00 INR is open")
                .doesNotContain("dp_1");
    }

    /** The rest is still owed, so the refund must stay on the owner's list until somebody has paid it. */
    @Test
    void disputeOverOnlyAPartClosesTheRefundOnceTheRestIsPaid() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        steps.dispute(ticket, "dp_1", "lost", "10000 inr");

        Answer refused = settle(ticket, WITH_DISPUTE);

        assertRefused(refused, 409, "DISPUTE_COVERS_TOO_LITTLE");
        assertThat(refused.body().at("/context/stillOwed/amount").asString()).isEqualTo("150.00");
        assertThat(steps.status(ticket)).isEqualTo("NEEDS_PERSON");

        steps.stripeHas(providerRefund("re_rest", null, ProviderRefundState.SUCCEEDED, "150.00"));
        jdbc.update("DELETE FROM mails");
        Map<String, Object> all = new HashMap<>(WITH_DISPUTE);
        all.put("understood", true);
        assertThat(settle(ticket, all).status()).isEqualTo(200);
        assertIsSettled(ticket);
        assertThat(bookings.text("SELECT body FROM mails"))
                .contains("We have paid 150.00 INR back to you", "the rest through your bank");
    }

    @Test
    void paymentOfTheRestInTheDashboardIsEnough() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        steps.dispute(ticket, "dp_1", "lost", "10000 inr");
        jdbc.update("DELETE FROM mails");

        steps.send(partial(ticket, "re_rest", "succeeded", "15000"));

        assertThat(steps.status(ticket)).isEqualTo("SUCCEEDED");
        assertThat(bookings.text("SELECT kind || ' ' || body FROM mails"))
                .startsWith("MONEY_BACK_THROUGH_BANK")
                .contains("We have paid 150.00 INR back to you", "the rest through your bank");
    }

    @Test
    void amountInAnotherCurrencyIsLeftToThePerson() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        steps.dispute(ticket, "dp_1", "lost", "300 usd");

        assertRefused(settle(ticket, Map.of("how", "DISPUTE")), 409, "WARNING_NOT_CONFIRMED");
        assertThat(settle(ticket, WITH_DISPUTE).status()).isEqualTo(200);
        assertIsSettled(ticket);
    }

    /** 100 were paid at the provider and 150 by the bank, which has now taken them back. */
    @Test
    void disputeThatIsWonAfterItClosedTheRefundOpensItAgainOverWhatIsReallyOwed() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        steps.dispute(ticket, "dp_1", "lost", "15000 inr");
        steps.stripeHas(providerRefund("re_part", null, ProviderRefundState.SUCCEEDED, "100.00"));
        Map<String, Object> all = new HashMap<>(WITH_DISPUTE);
        all.put("understood", true);
        assertThat(settle(ticket, all).status()).isEqualTo(200);
        jdbc.update("DELETE FROM mails");

        steps.dispute(ticket, "dp_1", "won", "15000 inr");

        assertThat(steps.column(ticket, "status || ' ' || (settled_at IS NULL) || ' ' || (finished_at IS NULL)"))
                .isEqualTo("NEEDS_PERSON true true");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_REQUIRED_MANUAL");
        assertThat(bookings.paymentStatus(ticket)).isEqualTo("SUCCESS");
        assertThat(alerts()).hasSize(1);
        assertThat(bookings.text("SELECT body FROM mails"))
                .contains("Still owed: 150.00 INR", "re_part SUCCEEDED 100.00");
        assertThat(new ApiCalls(client)
                        .get(owner, "/api/v1/owner/refunds?needsPerson=true")
                        .body()
                        .at("/items/0/refund/stillOwed/amount")
                        .asString())
                .isEqualTo("150.00");

        jdbc.update("DELETE FROM mails");
        steps.send(partial(ticket, "re_part", "succeeded", "10000"));
        assertThat(steps.status(ticket)).as("known already").isEqualTo("NEEDS_PERSON");
        steps.send(partial(ticket, "re_rest", "succeeded", "15000"));
        assertThat(steps.status(ticket)).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForList("SELECT kind FROM mails", String.class)).containsExactly("MONEY_PAID_BACK");
    }

    /** What has become true since the owner read about the part. */
    @Test
    void oneYesDoesNotCoverTheOtherWarning() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        steps.stripeHas(providerRefund("re_part", null, ProviderRefundState.SUCCEEDED, "100.00"));
        steps.dispute(ticket, "needs_response");

        Answer withoutDispute = settle(ticket, BY_BANK_UNDERSTOOD);
        assertRefused(withoutDispute, 409, "WARNING_NOT_CONFIRMED");
        assertThat(withoutDispute.body().at("/context/warning").asString())
                .contains("dp_1", "understoodDispute")
                .doesNotContain("Pay only the rest");
        Answer withoutPart =
                settle(ticket, Map.of("how", "BANK_TRANSFER", "reference", "UTR 4711", "understoodDispute", true));
        assertRefused(withoutPart, 409, "WARNING_NOT_CONFIRMED");
        assertThat(withoutPart.body().at("/context/warning").asString())
                .contains("Pay only the rest")
                .doesNotContain("dp_1");
        assertThat(steps.status(ticket)).isEqualTo("NEEDS_PERSON");
    }

    @Test
    void secondChargeThatTheBankHasPaidBackLeavesTheTicketAlone() {
        Ticket ticket = needsPerson("CONFIRMED", "DUPLICATE_PAYMENT");
        steps.dispute(ticket, "lost");
        jdbc.update("DELETE FROM mails");

        settle(ticket, WITH_DISPUTE);

        assertIsSettled(ticket);
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
        assertThat(bookings.text("SELECT body FROM mails"))
                .contains("charged twice", "has not changed")
                .doesNotContain("no valid ticket");
    }

    @ParameterizedTest
    @ValueSource(strings = {"none", "needs_response", "won", "warning_closed", "appeal_under_review"})
    void onlyALostDisputeCanCloseARefund(String dispute) {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        if (!dispute.equals("none")) {
            steps.dispute(ticket, dispute);
        }

        assertRefused(settle(ticket, WITH_DISPUTE), 409, "DISPUTE_COVERS_TOO_LITTLE");

        assertThat(steps.status(ticket)).isEqualTo("NEEDS_PERSON");
    }

    /** The customer may have got it another way. The owner has looked, and must not have to say "we have paid". */
    @Test
    void preventedDisputeCanCloseTheRefundAfterTheOwnerHasLooked() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        steps.dispute(ticket, "prevented");
        jdbc.update("DELETE FROM mails");

        Answer warned = settle(ticket, Map.of("how", "DISPUTE"));
        assertRefused(warned, 409, "WARNING_NOT_CONFIRMED");
        assertThat(warned.body().at("/context/warning").asString()).contains("Find out first");
        assertThat(settle(ticket, WITH_DISPUTE).status()).isEqualTo(200);

        assertThat(bookings.text("SELECT body FROM mails")).doesNotContain("We have paid");
    }

    /** The bank has paid 100, and the owner has transferred the rest. */
    @Test
    void customerReadsOnlyWhatWeHavePaidByHand() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        steps.dispute(ticket, "dp_1", "lost", "10000 inr");
        jdbc.update("DELETE FROM mails");

        Map<String, Object> byBank = Map.of("how", "BANK_TRANSFER", "understoodDispute", true);
        assertThat(settle(ticket, byBank).status()).isEqualTo(200);
        assertThat(bookings.text("SELECT body FROM mails")).contains("We have paid 150.00 INR back to you");

        steps.dispute(ticket, "dp_1", "won", "10000 inr");
        assertThat(steps.column(ticket, "status || ' ' || left_to_pay")).isEqualTo("NEEDS_PERSON 100.00");
        jdbc.update("DELETE FROM mails");
        assertThat(settle(ticket, BY_BANK).status()).isEqualTo(200);
        assertThat(bookings.text("SELECT body FROM mails")).contains("We have paid 250.00 INR back to you");
    }

    /** The owner paid the rest there, and that message came first. */
    @Test
    void namedRefundThatIsKnownAlreadyIsNotCountedTwice() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        steps.dispute(ticket, "dp_1", "lost", "10000 inr");
        steps.stripeHas(providerRefund("re_rest", null, ProviderRefundState.SUCCEEDED, "150.00"));
        jdbc.update("DELETE FROM mails");

        Answer settled = settle(
                ticket,
                Map.of(
                        "how",
                        "PROVIDER_DASHBOARD",
                        "reference",
                        "re_rest",
                        "understood",
                        true,
                        "understoodDispute",
                        true));
        steps.send(partial(ticket, "re_rest", "succeeded", "15000"));

        assertThat(settled.status()).as("%s", settled.body()).isEqualTo(200);
        assertThat(alerts()).isEmpty();
        assertThat(steps.column(ticket, "through_bank")).isEqualTo("100.00");
    }

    @ParameterizedTest
    @ValueSource(strings = {"won", "warning_closed"})
    void disputeThatBringsTheCustomerNothingIsNoReasonToWarn(String status) {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        steps.dispute(ticket, status);

        assertThat(settle(ticket, BY_BANK).status()).isEqualTo(200);
    }

    /** One "understood" answers both warnings, so the first answer has to name both. */
    @Test
    void partThatWasPaidAndADisputeAreNamedTogether() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        steps.dispute(ticket, "needs_response");
        steps.stripeHas(providerRefund("re_part", null, ProviderRefundState.SUCCEEDED, "100.00"));

        Answer warned = settle(ticket, BY_BANK);

        assertRefused(warned, 409, "WARNING_NOT_CONFIRMED");
        assertThat(warned.body().at("/context/warning").asString()).contains("Pay only the rest, 150.00 INR", "dp_1");
        assertThat(warned.body().at("/context/rest/amount").asString()).isEqualTo("150.00");
    }

    /** The dispute comes after we have asked the provider and before we save. */
    @Test
    void disputeThatComesInBetweenIsNotOverlooked() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        doAnswer(call -> {
                    steps.dispute(ticket, "needs_response");
                    return Optional.of(List.of());
                })
                .when(gateway)
                .findAllRefunds(any());

        assertRefused(settle(ticket, BY_BANK), 409, "WARNING_NOT_CONFIRMED");

        assertThat(steps.status(ticket)).isEqualTo("NEEDS_PERSON");
    }

    /** The owner saw the part, paid the rest in the dashboard and named it. */
    @Test
    void namedRefundOverExactlyTheRestIsNoSurprise() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        steps.stripeHas(providerRefund("re_part", null, ProviderRefundState.SUCCEEDED, "100.00"));
        Answer settled =
                settle(ticket, Map.of("how", "PROVIDER_DASHBOARD", "reference", "re_rest", "understood", true));
        assertThat(settled.status()).as("%s", settled.body()).isEqualTo(200);
        assertThat(steps.column(ticket, "left_to_pay")).isEqualTo("150.00");
        jdbc.update("DELETE FROM mails");

        steps.send(partial(ticket, "re_rest", "succeeded", "15000"));
        steps.send(partial(ticket, "re_part", "succeeded", "10000"));
        assertThat(alerts()).isEmpty();

        steps.send(partial(ticket, "re_other", "succeeded", "15000"));
        steps.send(partial(ticket, "re_other", "succeeded", "15000"));
        assertThat(alerts()).singleElement().asString().contains("may be paid twice");
    }

    @Test
    void namedRefundOverLessThanTheRestIsReported() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        steps.stripeHas(providerRefund("re_part", null, ProviderRefundState.SUCCEEDED, "100.00"));
        settle(ticket, Map.of("how", "PROVIDER_DASHBOARD", "reference", "re_rest", "understood", true));
        jdbc.update("DELETE FROM mails");

        steps.send(partial(ticket, "re_rest", "succeeded", "12000"));

        assertThat(alerts()).singleElement().asString().contains("too little");
        assertThat(bookings.text("SELECT body FROM mails")).contains("30.00 INR are missing");
    }

    /** The provider's list knows only IDs, and the sum of it says what the customer has got. */
    @Test
    void freeTextIsNoReferenceForARefundInTheDashboard() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        String before = everythingAbout(ticket);

        for (String text : List.of("refund in the dashboard, 3 May", "re_1 SUCCEEDED 999.00")) {
            assertRefused(
                    settle(ticket, Map.of("how", "PROVIDER_DASHBOARD", "reference", text)), 400, "INVALID_REQUEST");
        }
        assertThat(everythingAbout(ticket)).isEqualTo(before);

        assertThat(settle(ticket, Map.of("how", "CASH", "reference", "refund at the desk, 3 May"))
                        .status())
                .isEqualTo(200);
        assertThat(bookings.text("SELECT known_refunds::text FROM payments WHERE id = ?", ticket.paymentId()))
                .isEqualTo("{}");
    }

    /** The owner copies the wrong line: the refund that failed, or the part that was known before. */
    @ParameterizedTest
    @CsvSource({
        "re_failed, none",
        "re_part, none",
        "re_failed, needs_response",
        "re_part, needs_response",
        "re_failed, prevented"
    })
    void wrongRefundOfTheDashboardSettlesNothing(String reference, String dispute) {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        steps.report(ticket, "re_failed", null, "failed");
        steps.stripeHas(providerRefund("re_part", null, ProviderRefundState.SUCCEEDED, "100.00"));
        if (!dispute.equals("none")) {
            steps.dispute(ticket, dispute);
        }
        jdbc.update("DELETE FROM mails");
        String before = everythingAbout(ticket);

        Answer refused = settle(ticket, byDashboard(reference));

        assertRefused(refused, 409, "REFERENCE_COVERS_TOO_LITTLE");
        assertThat(refused.body().at("/context/stillOwed/amount").asString()).isEqualTo("150.00");
        assertThat(everythingAbout(ticket)).as("also no mail").isEqualTo(before);

        assertThat(settle(ticket, byDashboard("re_rest")).status()).isEqualTo(200);
        assertThat(steps.column(ticket, "left_to_pay || ' ' || through_bank")).isEqualTo("150.00 0.00");
        assertThat(jdbc.queryForList("SELECT kind FROM mails", String.class)).containsExactly("MONEY_PAID_BACK");
    }

    @Test
    void nobodyIsToldToPayARestThatTheBankHasPaid() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");
        steps.dispute(ticket, "dp_1", "lost", "10000 inr");
        steps.stripeHas(providerRefund("re_rest", null, ProviderRefundState.SUCCEEDED, "150.00"));

        Answer warned = settle(ticket, WITH_DISPUTE);

        assertRefused(warned, 409, "WARNING_NOT_CONFIRMED");
        assertThat(warned.body().at("/context/warning").asString())
                .contains("150.00 INR already", "Nothing is left to pay")
                .doesNotContain("Pay only the rest");
    }

    @Test
    void severalMessagesAboutOnePartAreToldOnceForEachState() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");

        steps.send(partial(ticket, "re_part", "pending", "10000"));
        steps.send(partial(ticket, "re_part", "pending", "10000"));
        assertThat(alerts()).hasSize(1);

        steps.send(partial(ticket, "re_part", "succeeded", "10000"));
        steps.send(partial(ticket, "re_part", "succeeded", "10000"));
        assertThat(alerts()).hasSize(2);

        steps.send(partial(ticket, "re_second", "succeeded", "5000"));
        assertThat(alerts()).hasSize(3);
    }

    @Test
    void wrongRequestsAreRefused() {
        Ticket ticket = needsPerson("REFUND_FAILED", "ADMIN");

        assertRefused(settle(ticket, Map.of()), 400, "INVALID_REQUEST");
        assertRefused(settle(ticket, Map.of("how", "PROVIDER_DASHBOARD")), 400, "INVALID_REQUEST");
        assertRefused(settle(ticket, Map.of("how", "PROVIDER_DASHBOARD", "reference", " ")), 400, "INVALID_REQUEST");
        assertRefused(settle(ticket, Map.of("how", "CASH", "reference", "a\u0000b")), 400, "INVALID_REQUEST");
        assertRefused(settle(ticket, Map.of("how", "CASH", "reference", "x".repeat(256))), 400, "INVALID_REQUEST");
        assertRefused(settle(ticket, Map.of("how", "BITCOIN")), 400, "MALFORMED_REQUEST");
        assertRefused(settle(owner, UUID.randomUUID(), BY_BANK), 404, "REFUND_NOT_FOUND");
        bookings.createAdmin();
        assertRefused(
                settle(logins.tokenOf(PaidBookings.ADMIN_EMAIL), steps.refundId(ticket), BY_BANK),
                403,
                "ACCESS_DENIED");

        assertThat(steps.status(ticket)).isEqualTo("NEEDS_PERSON");
    }

    private static Map<String, Object> byDashboard(String reference) {
        return Map.of(
                "how", "PROVIDER_DASHBOARD", "reference", reference, "understood", true, "understoodDispute", true);
    }

    private Ticket needsPerson(String bookingStatus, String kind) {
        Ticket ticket = bookings.ticket();
        jdbc.update("UPDATE bookings SET status = ?::booking_status WHERE id = ?", bookingStatus, ticket.bookingId());
        jdbc.update("""
                INSERT INTO refunds (theater_id, booking_id, payment_id, amount, currency, kind, reason, booking_status_before,
                                     status, provider_idempotency_key, next_attempt_at)
                VALUES ((SELECT c.theater_id FROM bookings b JOIN showtimes s ON s.id = b.showtime_id
                         JOIN screens c ON c.id = s.screen_id WHERE b.id = ?), ?, ?, 250.00, 'INR', ?, 'Reason', 'CONFIRMED', 'NEEDS_PERSON', 'key-1', now())
                """, ticket.bookingId(), ticket.bookingId(), ticket.paymentId(), kind);
        return ticket;
    }

    /** @param amount in the smallest unit */
    private static String partial(Ticket ticket, String providerRefundId, String status, String amount) {
        String type = "failed".equals(status) ? "refund.failed" : "refund.updated";
        return StripeWebhooks.refundPayload(type, providerRefundId, null, ticket.transactionId(), status)
                .replace("25000", amount);
    }

    private List<String> alerts() {
        return jdbc.queryForList("SELECT subject FROM mails WHERE kind = 'ADMIN_ALERT'", String.class);
    }

    private void assertIsSettled(Ticket ticket) {
        assertThat(steps.column(
                        ticket,
                        "status || ' ' || (finished_at IS NOT NULL) || ' ' || (settled_at IS NOT NULL)"
                                + " || ' ' || (SELECT email FROM users WHERE id = settled_by)"))
                .isEqualTo("SUCCEEDED true true owner@x.io");
        assertThat(bookings.text(
                        "SELECT status || ' ' || (provider_refund_id IS NULL) FROM payments WHERE id = ?",
                        ticket.paymentId()))
                .isEqualTo("REFUNDED true");
    }

    private String everythingAbout(Ticket ticket) {
        return bookings.text("""
                SELECT b::text || p::text || r::text || s::text || (SELECT count(*) FROM admin_audit_log)
                       || (SELECT count(*) FROM mails)
                FROM bookings b JOIN payments p ON p.booking_id = b.id JOIN refunds r ON r.booking_id = b.id
                JOIN seats s ON s.id = ? WHERE b.id = ?
                """, ticket.seatId(), ticket.bookingId());
    }

    private static void assertRefused(Answer answer, int status, String code) {
        assertThat(answer.status()).as("%s", answer.body()).isEqualTo(status);
        assertThat(answer.code()).isEqualTo(code);
    }

    private Answer settle(Ticket ticket, Map<String, ?> body) {
        return settle(owner, steps.refundId(ticket), body);
    }

    private Answer settle(String token, UUID refundId, Map<String, ?> body) {
        return new ApiCalls(client).post(token, "/api/v1/owner/refunds/" + refundId + "/settle", body);
    }
}
