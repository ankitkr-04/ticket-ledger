package com.ticketledger.integration.show;

import static com.ticketledger.support.Cinema.inDays;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.Cinema;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

/** A cancelled show stays as its customers knew it, and nobody can get a seat in it. */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class CancelledShowIntegrationTest {

    private static final Instant START = inDays(2);

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    private Cinema cinema;
    private String show;

    @BeforeEach
    void cancelAShow() {
        cinema = new Cinema(client, jdbc, logins);
        show = cinema.onSale(START);
        cancel(show);
    }

    @Test
    void nothingAboutItCanBeChanged() {
        Map<String, Object> before = row();
        long version = cinema.read(show).version();

        List<Answer> refused = List.of(
                cinema.patch(show + "/status", Map.of("status", "PAUSED", "reason", "Projector")),
                cinema.patch(
                        show, Map.of("version", version, "startTime", inDays(3).toString())),
                cinema.patch(show, Map.of("version", version, "holdMinutes", 7)),
                cinema.reprice(show, version, "300.00"),
                cinema.blockAt(version, show, "A1"),
                cinema.delete(show));

        assertThat(refused).allSatisfy(answer -> {
            assertThat(answer.status()).isEqualTo(409);
            assertThat(answer.code()).isEqualTo("SHOWTIME_ALREADY_CANCELLED");
        });
        assertThat(row()).isEqualTo(before);
        assertThat(cinema.seatsThatAreNotFree(show)).isEmpty();
    }

    @Test
    void itIsNeverOnSaleAgain() {
        assertThat(cinema.startSale(show).code()).isEqualTo("SHOWTIME_NOT_DRAFT");
        assertThat(cinema.book(show, "A1").code()).isEqualTo("SHOWTIME_CLOSED");
        assertThat(cinema.read(show).body().path("status").asString()).isEqualTo("CANCELLED");
        assertThat(cinema.seatsThatAreNotFree(show)).isEmpty();
    }

    @Test
    void statusCannotBeSetWithoutCancelling() {
        String other = cinema.onSale(inDays(3));

        Answer answer = cinema.patch(other + "/status", Map.of("status", "CANCELLED"));

        assertThat(answer.status()).isEqualTo(400);
        assertThat(answer.code()).isEqualTo("INVALID_STATUS_TRANSITION");
    }

    @Test
    void itsScreenIsFreeForOneOtherShow() {
        assertThat(cinema.create(START).status()).isEqualTo(201);
        assertThat(cinema.create(START).code()).isEqualTo("SHOWTIMES_OVERLAP");
    }

    @ParameterizedTest
    @CsvSource({"ACTIVE, now(), 'OTHER'", "CANCELLED, NULL, NULL", "CANCELLED, now(), NULL", "CANCELLED, NULL, 'OTHER'"
    })
    void timeAndReasonBelongToACancelledShow(String status, String at, String reason) {
        String text = reason.equals("NULL") ? reason : "'" + reason + "'";
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE showtimes SET status = '%s', cancelled_at = %s, cancel_reason = %s WHERE id = '%s'"
                                .formatted(status, at, text, show)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_showtime_cancelled");
    }

    private Map<String, Object> row() {
        return jdbc.queryForMap("SELECT * FROM showtimes WHERE id = ?::uuid", show);
    }

    private void cancel(String showtime) {
        jdbc.update(
                "UPDATE showtimes SET status = 'CANCELLED', cancelled_at = now(), cancel_reason = 'TECHNICAL_PROBLEM'"
                        + " WHERE id = ?::uuid",
                showtime);
    }
}
