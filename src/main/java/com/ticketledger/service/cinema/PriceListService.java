package com.ticketledger.service.cinema;

import java.time.DayOfWeek;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.properties.CinemaProperties;
import com.ticketledger.domain.entity.Movie;
import com.ticketledger.domain.entity.PriceListLine;
import com.ticketledger.domain.entity.Screen;
import com.ticketledger.domain.entity.SeatType;
import com.ticketledger.domain.entity.Theater;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.repository.MovieRepository;
import com.ticketledger.domain.repository.PriceListLineRepository;
import com.ticketledger.domain.repository.ScreenRepository;
import com.ticketledger.domain.repository.TheaterRepository;
import com.ticketledger.dto.cinema.ChangePriceListRequest;
import com.ticketledger.dto.cinema.ChangePriceListRequest.Line;
import com.ticketledger.dto.cinema.PriceListResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.rights.AdminAuditLogService;

import lombok.RequiredArgsConstructor;

/** The price list of a cinema is saved as a whole. New shows copy their prices from it, so a change hits no old one. */
@Service
@RequiredArgsConstructor
public class PriceListService {

    private final TheaterRepository theaterRepository;
    private final PriceListLineRepository lineRepository;
    private final MovieRepository movieRepository;
    private final ScreenRepository screenRepository;
    private final EntityManager entityManager;
    private final CinemaLocks locks;
    private final AllowedPrices allowedPrices;
    private final AdminAuditLogService auditLog;
    private final CinemaProperties properties;

    /** Both queries see the same moment, so the version always belongs to the lines. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PriceListResponse find(UUID theaterId) {
        Theater theater = theaterRepository
                .findById(theaterId)
                .orElseThrow(() -> new ApplicationException(ErrorCode.THEATER_NOT_FOUND, Map.of("id", theaterId)));
        return answer(theater, lineRepository.findOfTheater(theaterId));
    }

    @Transactional
    public PriceListResponse replace(UUID theaterId, ChangePriceListRequest request, UUID adminId) {
        // Not shared: a show that is made now takes either the old list or the new one.
        Theater theater = locks.theater(theaterId);
        theater.requireVersion(request.version());
        List<PriceListLine> old = lineRepository.findOfTheater(theaterId);
        requireNoMistakes(theaterId, request.lines(), old);
        PriceListResponse before = answer(theater, old);

        lineRepository.deleteOfTheater(theaterId);
        request.lines().forEach(line -> entityManager.persist(newLine(theater, line)));
        theater.raiseVersion();
        entityManager.flush();

        PriceListResponse after = answer(theater, lineRepository.findOfTheater(theaterId));
        auditLog.logTheaterChange(AdminLogAction.CHANGE_PRICE_LIST, theater, adminId, before, after);
        return after;
    }

    /** The caller holds a lock on the theatre. */
    List<PriceLine> lines(UUID theaterId) {
        return lineRepository.findOfTheater(theaterId).stream()
                .map(PriceListService::withoutDatabase)
                .toList();
    }

    private PriceListLine newLine(Theater theater, Line line) {
        var entity = new PriceListLine();
        entity.setTheater(theater);
        entity.setSeatType(entityManager.getReference(SeatType.class, line.seatTypeId()));
        entity.setMovie(line.movieId() == null ? null : movieRepository.getReferenceById(line.movieId()));
        entity.setScreen(line.screenId() == null ? null : screenRepository.getReferenceById(line.screenId()));
        entity.setWeekdays(
                line.weekdays() == null
                        ? null
                        : line.weekdays().stream().sorted().map(DayOfWeek::name).toList());
        entity.setAmount(line.price().amount());
        return entity;
    }

    /** Names all mistakes at once, by the lines that have them. */
    private void requireNoMistakes(UUID theaterId, List<Line> lines, List<PriceListLine> old) {
        if (lines.size() > properties.maxPriceLines()) {
            throw new ApplicationException(
                    ErrorCode.INVALID_PRICES, Map.of("lines", lines.size(), "maximum", properties.maxPriceLines()));
        }
        Set<UUID> types =
                locks.sharedSeatTypes(theaterId, idsOf(lines, Line::seatTypeId)).keySet();
        Set<UUID> movies = movieRepository.findVisibleIds(idsOf(lines, Line::movieId));
        Set<UUID> screens = screenRepository.findVisibleIds(theaterId, idsOf(lines, Line::screenId));
        List<PriceLine> oldLines =
                old.stream().map(PriceListService::withoutDatabase).toList();
        List<PriceLine> newLines =
                lines.stream().map(PriceListService::withoutDatabase).toList();

        Set<String> unknownId = new LinkedHashSet<>();
        Set<String> sameDay = new LinkedHashSet<>();
        Set<String> notAllowed = new LinkedHashSet<>();
        for (int i = 0; i < lines.size(); i++) {
            PriceLine line = newLines.get(i);
            // A line whose movie or screen was hidden since may stay in the list. It fits no show.
            boolean isKnown = types.contains(line.seatTypeId())
                    && ((isIn(movies, line.movieId()) && isIn(screens, line.screenId()))
                            || oldLines.stream().anyMatch(line::isAboutTheSame));
            if (!isKnown) {
                unknownId.add(name(i));
            }
            if (!allowedPrices.allows(lines.get(i).price())) {
                notAllowed.add(name(i));
            }
            for (int other = 0; other < i; other++) {
                if (line.contradicts(newLines.get(other))) {
                    sameDay.add(name(other));
                    sameDay.add(name(i));
                }
            }
        }
        Map<String, Object> mistakes = new LinkedHashMap<>();
        if (!unknownId.isEmpty()) {
            mistakes.put("unknownId", unknownId);
        }
        if (!sameDay.isEmpty()) {
            mistakes.put("sameDay", sameDay);
        }
        if (!notAllowed.isEmpty()) {
            mistakes.put("priceNotAllowed", notAllowed);
            mistakes.putAll(allowedPrices.limits());
        }
        if (!mistakes.isEmpty()) {
            throw new ApplicationException(ErrorCode.INVALID_PRICES, mistakes);
        }
    }

    private static boolean isIn(Set<UUID> known, @Nullable UUID id) {
        return id == null || known.contains(id);
    }

    /** As in the errors of a field. */
    private static String name(int index) {
        return "lines[" + index + "]";
    }

    private static Set<UUID> idsOf(List<Line> lines, Function<Line, @Nullable UUID> id) {
        return lines.stream().map(id).filter(Objects::nonNull).collect(Collectors.toSet());
    }

    private static PriceLine withoutDatabase(Line line) {
        return new PriceLine(
                line.seatTypeId(),
                line.movieId(),
                line.screenId(),
                line.weekdays() == null ? Set.of() : Set.copyOf(line.weekdays()),
                line.price().amount());
    }

    private static PriceLine withoutDatabase(PriceListLine line) {
        List<DayOfWeek> days = line.getDays();
        return new PriceLine(
                line.getSeatType().getId(),
                line.getMovie() == null ? null : line.getMovie().getId(),
                line.getScreen() == null ? null : line.getScreen().getId(),
                days == null ? Set.of() : Set.copyOf(days),
                line.getAmount());
    }

    private PriceListResponse answer(Theater theater, List<PriceListLine> lines) {
        return new PriceListResponse(
                theater.getVersion(),
                lines.stream()
                        .map(this::answer)
                        .sorted(Comparator.comparing(PriceListResponse.Line::seatType)
                                .thenComparing(
                                        PriceListResponse.Line::movie, Comparator.nullsFirst(Comparator.naturalOrder()))
                                .thenComparing(
                                        PriceListResponse.Line::screen,
                                        Comparator.nullsFirst(Comparator.naturalOrder()))
                                .thenComparing(line -> line.weekdays() == null
                                        ? ""
                                        : line.weekdays().toString()))
                        .toList());
    }

    private PriceListResponse.Line answer(PriceListLine line) {
        Movie movie = line.getMovie();
        Screen screen = line.getScreen();
        return new PriceListResponse.Line(
                line.getSeatType().getId(),
                line.getSeatType().getName(),
                movie == null ? null : movie.getId(),
                movie == null ? null : movie.getTitle(),
                screen == null ? null : screen.getId(),
                screen == null ? null : screen.getName(),
                line.getDays(),
                allowedPrices.of(line.getAmount()));
    }
}
