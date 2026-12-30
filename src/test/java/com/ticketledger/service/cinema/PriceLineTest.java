package com.ticketledger.service.cinema;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.ticketledger.service.cinema.PriceLine.Show;

/** Which line of a price list wins. */
class PriceLineTest {

    private static final UUID PREMIUM = new UUID(1, 1);
    private static final UUID REGULAR = new UUID(1, 2);
    private static final UUID MOVIE = new UUID(2, 1);
    private static final UUID SCREEN = new UUID(3, 1);
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    /** Lines are written as "movie screen days price", with - for "all". The show is MOVIE on SCREEN on a Saturday. */
    @ParameterizedTest(name = "{0}: {2}")
    @CsvSource(delimiter = '|', textBlock = """
            general line                       | - - - 100                                          | 100
            movie before general               | - - - 100, m - - 200                               | 200
            screen before general              | - - - 100, - s - 300                               | 300
            weekday before general             | - - - 100, - - SATURDAY 400                        | 400
            movie before screen                | - s - 300, m - - 200                               | 200
            movie before screen and weekday    | - s SATURDAY 350, m - - 200                        | 200
            movie and screen before movie      | m - - 200, m s - 500                               | 500
            movie and screen before weekday    | m - SATURDAY 250, m s - 500                        | 500
            screen before weekday              | - - SATURDAY 400, - s - 300                        | 300
            weekday decides if rest is equal   | m s - 500, m s SATURDAY 600                        | 600
            other weekday does not fit         | - - - 100, - - SUNDAY 400                          | 100
            one of several weekdays            | - - - 100, - - FRIDAY+SATURDAY 400                 | 400
            other movie does not fit           | - - - 100, x - - 200                               | 100
            other screen does not fit          | - - - 100, - x - 300                               | 100
            movie on another screen            | m x - 500, - - - 100                               | 100
            nothing fits                       | x - - 200, - - SUNDAY 400                          |
            no line at all                     |                                                    |
            """)
    void theLineThatFitsBestWins(String name, String lines, BigDecimal expected) {
        List<PriceLine> list = new ArrayList<>(parse(lines));
        list.add(new PriceLine(REGULAR, MOVIE, SCREEN, Set.of(), new BigDecimal(999)));
        var saturday = Show.at(Instant.parse("2027-01-09T12:00:00Z"), INDIA, MOVIE, SCREEN);

        assertThat(PriceLine.best(list, PREMIUM, saturday).orElse(null)).isEqualTo(expected);
        assertThat(PriceLine.best(list.reversed(), PREMIUM, saturday).orElse(null))
                .as("the order of the lines says nothing")
                .isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
        "2027-01-08T18:29:00Z, Asia/Kolkata, FRIDAY",
        "2027-01-08T18:30:00Z, Asia/Kolkata, SATURDAY", // Midnight in India, Friday evening in UTC.
        "2027-01-09T02:00:00Z, America/New_York, FRIDAY",
        "2027-01-09T02:00:00Z, Etc/UTC, SATURDAY"
    })
    void weekdayIsTheOneInTheCinema(Instant start, ZoneId zone, DayOfWeek day) {
        assertThat(Show.at(start, zone, MOVIE, SCREEN).day()).isEqualTo(day);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            - - - 1                | - - - 2                | true
            - - MONDAY+SUNDAY 1    | - - SUNDAY 2           | true
            - - MONDAY 1           | - - SUNDAY 2           | false
            - - - 1                | - - SUNDAY 2           | false
            m - - 1                | - - - 2                | false
            m s - 1                | m x - 2                | false
            m s SUNDAY 1           | m s SUNDAY 1           | true
            """)
    void twoLinesForTheSameDayContradict(String one, String other, boolean expected) {
        PriceLine first = parse(one).getFirst();
        PriceLine second = parse(other).getFirst();

        assertThat(first.contradicts(second)).isEqualTo(expected);
        assertThat(second.contradicts(first)).isEqualTo(expected);
    }

    private static List<PriceLine> parse(String lines) {
        if (lines == null) {
            return List.of();
        }
        return Arrays.stream(lines.split(",", -1)).map(PriceLineTest::parseLine).toList();
    }

    private static PriceLine parseLine(String line) {
        String[] parts = line.strip().split(" ", -1);
        Set<DayOfWeek> days = parts[2].equals("-")
                ? Set.of()
                : Arrays.stream(parts[2].split("\\+", -1))
                        .map(DayOfWeek::valueOf)
                        .collect(Collectors.toSet());
        return new PriceLine(PREMIUM, id(parts[0], MOVIE), id(parts[1], SCREEN), days, new BigDecimal(parts[3]));
    }

    private static UUID id(String text, UUID known) {
        return switch (text) {
            case "-" -> null;
            case "x" -> new UUID(9, 9);
            default -> known;
        };
    }
}
