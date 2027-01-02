package com.ticketledger.integration.refund;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import com.ticketledger.domain.enums.RefundKind;
import com.ticketledger.domain.enums.SettlementMethod;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;

/** What the table of refunds accepts, whatever the program does. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
class RefundRowIntegrationTest {

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private JdbcTemplate jdbc;

    private Ticket ticket;

    @BeforeEach
    void createRefund() {
        bookings.createAdmin();
        ticket = bookings.ticket();
        jdbc.update("""
                INSERT INTO refunds (theater_id, booking_id, payment_id, amount, currency, kind, reason, booking_status_before,
                                     status, provider_idempotency_key)
                SELECT (SELECT c.theater_id FROM bookings b JOIN showtimes s ON s.id = b.showtime_id
                         JOIN screens c ON c.id = s.screen_id WHERE b.id = booking_id), booking_id, id, amount, currency, 'ADMIN', 'Broken', 'CONFIRMED', 'NEEDS_PERSON', 'key'
                FROM payments WHERE id = ?
                """, ticket.paymentId());
    }

    @ParameterizedTest
    @EnumSource
    void everyKindCanBeSaved(RefundKind kind) {
        assertThat(jdbc.update("UPDATE refunds SET kind = ?", kind.name())).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource
    void everyWayToSettleCanBeSaved(SettlementMethod how) {
        assertThat(settle("'" + PaidBookings.ADMIN + "'", "now()", "'" + how + "'", "'re_1'"))
                .isEqualTo(1);
    }

    @Test
    void referenceIsOnlyNeededForTheProvider() {
        assertThat(settle("'" + PaidBookings.ADMIN + "'", "now()", "'CASH'", "NULL"))
                .isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource(
            quoteCharacter = '"',
            value = {
                "NULL, now(), 'CASH', NULL",
                "ADMIN, NULL, 'CASH', NULL",
                "ADMIN, now(), NULL, NULL",
                "NULL, NULL, NULL, 'slip 7'",
                "ADMIN, now(), 'CHEQUE', NULL",
                "ADMIN, now(), 'PROVIDER_DASHBOARD', NULL",
                "ADMIN, now(), 'PROVIDER_DASHBOARD', ' '",
            })
    void halfASettlementIsRefused(String by, String at, String how, String reference) {
        assertThatThrownBy(() -> settle(by.replace("ADMIN", "'" + PaidBookings.ADMIN + "'"), at, how, reference))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_refund_settled");
    }

    private int settle(String by, String at, String how, String reference) {
        return jdbc.update(
                "UPDATE refunds SET settled_by = %s, settled_at = %s, settled_how = %s, settled_reference = %s"
                        .formatted(by, at, how, reference));
    }
}
