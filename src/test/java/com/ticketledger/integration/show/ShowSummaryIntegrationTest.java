package com.ticketledger.integration.show;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.dto.show.ShowSummary;
import com.ticketledger.support.IntegrationTest;

import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@Sql("/sql/seed_showtime_pause_test.sql")
class ShowSummaryIntegrationTest {

    private static final UUID FIRST = UUID.fromString("01937b5c-9444-7000-8000-000000000001");
    private static final UUID SECOND = UUID.fromString("01937b5c-9444-7000-8000-000000000002");

    @Autowired
    private ShowtimeRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JsonMapper json;

    /** Without a transaction nothing can be loaded later, so all of it came with the one query. */
    @Test
    void oneQueryGivesSeveralShowsAlsoIfEverythingIsHidden() {
        jdbc.update("UPDATE movies SET title = 'Dune', duration_minutes = 155, age_rating = 'UA 13+',"
                + " thumbnail_url = 'https://img.test/dune.jpg', deleted_at = now()");
        jdbc.update("UPDATE theaters SET name = 'Regal', city = 'Goa', address = NULL, time_zone = 'Asia/Kolkata',"
                + " deleted_at = now()");
        jdbc.update("UPDATE screens SET name = 'Screen 1', deleted_at = now()");
        jdbc.update("UPDATE showtimes SET deleted_at = now()");

        List<ShowSummary> shows = repository.findWithMovieAndTheater(List.of(FIRST, SECOND, UUID.randomUUID())).stream()
                .map(ShowSummary::fromEntity)
                .toList();

        assertThat(shows).extracting(ShowSummary::id).containsExactlyInAnyOrder(FIRST, SECOND);
        assertThat(shows).allSatisfy(show -> {
            assertThat(show.screen()).isEqualTo("Screen 1");
            assertThat(show.language()).isEqualTo("Hindi");
            assertThat(show.startTime()).isBefore(show.endTime());
            var body = json.valueToTree(show);
            assertThat(body.at("/movie/title").asString()).isEqualTo("Dune");
            assertThat(body.at("/movie/thumbnailUrl").asString()).isEqualTo("https://img.test/dune.jpg");
            assertThat(body.at("/movie/ageRating").asString()).isEqualTo("UA 13+");
            assertThat(body.at("/movie/durationMinutes").asInt()).isEqualTo(155);
            assertThat(body.at("/theater").propertyNames()).containsExactlyInAnyOrder("id", "name", "city", "timeZone");
            assertThat(body.at("/theater/timeZone").asString()).isEqualTo("Asia/Kolkata");
        });
        assertThat(repository.findWithMovieAndTheater(List.of())).isEmpty();
    }
}
