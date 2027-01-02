package com.ticketledger.service.cinema;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.properties.BookingProperties;
import com.ticketledger.config.properties.CinemaProperties;
import com.ticketledger.domain.entity.Movie;
import com.ticketledger.domain.entity.Screen;
import com.ticketledger.domain.entity.SeatType;
import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.entity.ShowtimePrice;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.enums.SeatStatus;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.ScreenSeatRepository;
import com.ticketledger.domain.repository.SeatRepository;
import com.ticketledger.domain.repository.SeatRepository.NamedSeat;
import com.ticketledger.domain.repository.ShowtimePriceRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.dto.cinema.NamedSeatType;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.common.Money;
import com.ticketledger.dto.show.ChangeBlockedSeatsRequest;
import com.ticketledger.dto.show.ChangeShowtimePricesRequest;
import com.ticketledger.dto.show.ChangeShowtimeRequest;
import com.ticketledger.dto.show.CreateShowtimesRequest;
import com.ticketledger.dto.show.ShowtimeDetailsResponse;
import com.ticketledger.dto.show.ShowtimeResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.booking.SeatOwnershipService;
import com.ticketledger.service.cinema.PriceLine.Show;
import com.ticketledger.service.rights.AdminAuditLogService;
import com.ticketledger.util.Constraints;

import lombok.RequiredArgsConstructor;

/**
 * Plans shows until they are over. A show has copies of the seats and prices, so a later change of the seat plan or the
 * price list does not touch it. Its movie and time change only while nobody has booked.
 */
@Service
@RequiredArgsConstructor
public class ShowtimePlanningService {

    private static final String NO_OVERLAP = "no_screen_overlap";

    private final ShowtimeRepository showtimeRepository;
    private final ShowtimePriceRepository priceRepository;
    private final BookingRepository bookingRepository;
    private final SeatRepository seatRepository;
    private final ScreenSeatRepository screenSeatRepository;
    private final PriceListService priceListService;
    private final SeatOwnershipService seatOwnershipService;
    private final ShowtimeQueryService queries;
    private final AllowedPrices allowedPrices;
    private final CinemaLocks locks;
    private final AdminAuditLogService auditLog;
    private final CinemaProperties properties;
    private final BookingProperties bookingProperties;

    private record LoggedPrice(UUID seatTypeId, String name, Money price) {}

    /** All of them, or none. */
    @Transactional
    public ListResponse<ShowtimeResponse> create(UUID screenId, CreateShowtimesRequest request, UUID adminId) {
        Screen screen = locks.screen(screenId);
        Movie movie = locks.sharedMovie(request.movieId());
        requirePossible(request.startTimes());
        requireAllowedHold(request.holdMinutes());
        List<SeatType> types = screenSeatRepository.findTypes(screenId);
        if (types.isEmpty()) {
            throw new ApplicationException(ErrorCode.SCREEN_WITHOUT_SEATS);
        }
        List<PriceLine> priceList = priceListService.lines(screen.getTheater().getId());

        List<Showtime> created = new ArrayList<>();
        for (Instant start : request.startTimes()) {
            var showtime = new Showtime();
            showtime.setScreen(screen);
            showtime.setLanguage(request.language());
            showtime.setFormat(request.format());
            showtime.setHoldMinutes(request.holdMinutes());
            schedule(showtime, movie, start);
            Showtime saved = saveUnlessOverlapping(showtime);
            seatRepository.copyFromScreen(saved.getId(), screenId);
            copyPrices(saved, types, priceList);
            created.add(saved);
        }
        priceRepository.flush();

        List<ShowtimeResponse> answers =
                queries.summaries(created.stream().map(Showtime::getId).toList());
        Map<UUID, ShowtimeResponse> byId =
                answers.stream().collect(Collectors.toMap(ShowtimeResponse::id, Function.identity()));
        created.forEach(showtime -> auditLog.logShowtimeChange(
                AdminLogAction.CREATE_SHOWTIME, showtime, adminId, null, byId.get(showtime.getId())));
        return new ListResponse<>(answers, null);
    }

    /** The prices stay, also if the new day would have others. */
    @Transactional
    public ShowtimeResponse change(UUID showtimeId, ChangeShowtimeRequest request, UUID adminId) {
        locks.screenOf(showtimeId);
        Movie newMovie = request.movieId() == null ? null : locks.sharedMovie(request.movieId());
        Showtime showtime = locks.showtime(showtimeId);
        showtime.requireNotCancelled();
        showtime.requireVersion(request.version());
        if (!isOnlyAboutHolds(request)) {
            requireNoBooking(showtimeId);
        }
        if (showtime.hasStarted()) {
            throw new ApplicationException(ErrorCode.SHOWTIME_STARTED, Map.of("startTime", showtime.getStartTime()));
        }
        if (request.startTime() != null) {
            requirePossible(List.of(request.startTime()));
        }
        ShowtimeResponse before = queries.summary(showtimeId);

        if (request.language() != null) {
            showtime.setLanguage(request.language());
        }
        if (request.format() != null) {
            showtime.setFormat(request.format());
        }
        if (request.holdMinutes() != null) {
            Integer minutes = request.holdMinutes().orElse(null);
            requireAllowedHold(minutes);
            showtime.setHoldMinutes(minutes);
        }
        if (newMovie != null || request.startTime() != null) {
            schedule(
                    showtime,
                    newMovie == null ? showtime.getMovie() : newMovie,
                    Objects.requireNonNullElse(request.startTime(), showtime.getStartTime()));
        }
        saveUnlessOverlapping(showtime);

        ShowtimeResponse after = queries.summary(showtimeId);
        auditLog.logShowtimeChange(AdminLogAction.CHANGE_SHOWTIME, showtime, adminId, before, after);
        return after;
    }

    @Transactional
    public void hide(UUID showtimeId, UUID adminId) {
        Showtime showtime = locks.showtime(showtimeId);
        showtime.requireNotCancelled();
        requireNoBooking(showtimeId);
        auditLog.logShowtimeChange(
                AdminLogAction.DELETE_SHOWTIME, showtime, adminId, queries.summary(showtimeId), null);
        showtime.hide();
    }

    /** Also while it is on sale. Bookings read the prices under a shared lock on the showtime, so each gets one list. */
    @Transactional
    @Retryable(
            includes = PessimisticLockingFailureException.class,
            maxRetries = 3,
            delay = 100,
            jitter = 50,
            multiplier = 2)
    public ShowtimeDetailsResponse changePrices(UUID showtimeId, ChangeShowtimePricesRequest request, UUID adminId) {
        Showtime showtime = locks.showtime(showtimeId);
        showtime.requireNotCancelled();
        showtime.requireVersion(request.version());
        Map<UUID, SeatType> types = seatRepository.findTypes(showtimeId).stream()
                .collect(Collectors.toMap(SeatType::getId, Function.identity()));
        requireOnePriceForEach(types, request.prices());
        Map<UUID, ShowtimePrice> prices = priceRepository.findWithTypeOfShowtime(showtimeId).stream()
                .collect(Collectors.toMap(price -> price.getSeatType().getId(), Function.identity()));
        List<LoggedPrice> before = forLog(prices.values());

        for (ChangeShowtimePricesRequest.Price wanted : request.prices()) {
            SeatType type = Objects.requireNonNull(types.get(wanted.seatTypeId()));
            BigDecimal amount = wanted.price().amount();
            ShowtimePrice price = prices.computeIfAbsent(
                    type.getId(), id -> priceRepository.save(new ShowtimePrice(showtime, type, amount)));
            price.setAmount(amount);
        }
        showtime.raiseVersion();
        showtimeRepository.flush();

        auditLog.logShowtimeChange(
                AdminLogAction.CHANGE_SHOWTIME_PRICES, showtime, adminId, before, forLog(prices.values()));
        return queries.find(showtimeId);
    }

    @Transactional
    public ShowtimeDetailsResponse changeBlockedSeats(
            UUID showtimeId, ChangeBlockedSeatsRequest request, UUID adminId) {
        // A shared lock would be enough against bookings, but two admins must not mix their lists.
        Showtime showtime = locks.showtime(showtimeId);
        showtime.requireNotCancelled();
        showtime.requireVersion(request.version());
        List<NamedSeat> seats = seatRepository.findNames(showtimeId);
        Map<String, UUID> ids = seats.stream().collect(Collectors.toMap(NamedSeat::name, NamedSeat::id));
        List<String> unknown =
                request.seats().stream().filter(name -> !ids.containsKey(name)).toList();
        if (!unknown.isEmpty()) {
            throw new ApplicationException(ErrorCode.SEATS_NOT_FOUND, Map.of("seats", unknown));
        }
        Set<String> before = seats.stream()
                .filter(seat -> seat.status() == SeatStatus.BLOCKED)
                .map(NamedSeat::name)
                .collect(Collectors.toCollection(TreeSet::new));

        seatOwnershipService.block(
                showtimeId, request.seats().stream().map(ids::get).collect(Collectors.toSet()));
        showtime.raiseVersion();
        showtimeRepository.flush();

        auditLog.logShowtimeChange(
                AdminLogAction.CHANGE_BLOCKED_SEATS, showtime, adminId, before, new TreeSet<>(request.seats()));
        return queries.find(showtimeId);
    }

    private void schedule(Showtime showtime, Movie movie, Instant start) {
        Instant end = start.plus(Duration.ofMinutes(movie.getDurationMinutes()));
        showtime.setMovie(movie);
        showtime.setStartTime(start);
        showtime.setEndTime(end);
        showtime.setFreeAt(end.plus(properties.breakOf(showtime.getScreen().getTheater())));
    }

    /** Nobody looks first whether the time is free: PostgreSQL decides, also between two requests. */
    private Showtime saveUnlessOverlapping(Showtime showtime) {
        try {
            return showtimeRepository.saveAndFlush(showtime);
        } catch (DataIntegrityViolationException e) {
            throw Constraints.isRefusedBy(NO_OVERLAP, e)
                    ? new ApplicationException(
                            ErrorCode.SHOWTIMES_OVERLAP, Map.of("startTime", showtime.getStartTime()))
                    : e;
        }
    }

    private void copyPrices(Showtime showtime, List<SeatType> types, List<PriceLine> priceList) {
        var show = Show.at(
                showtime.getStartTime(),
                showtime.getScreen().getTheater().getTimeZone(),
                showtime.getMovie().getId(),
                showtime.getScreen().getId());
        for (SeatType type : types) {
            PriceLine.best(priceList, type.getId(), show)
                    .ifPresent(amount -> priceRepository.save(new ShowtimePrice(showtime, type, amount)));
        }
    }

    /** Nobody was told how long their hold would be before they had it, so this can change while others have booked. */
    private static boolean isOnlyAboutHolds(ChangeShowtimeRequest request) {
        return request.holdMinutes() != null
                && request.movieId() == null
                && request.startTime() == null
                && request.language() == null
                && request.format() == null;
    }

    private void requireAllowedHold(@Nullable Integer minutes) {
        if (minutes == null) {
            return;
        }
        Duration hold = Duration.ofMinutes(minutes);
        Duration shortest = bookingProperties.shortestHold();
        Duration longest = bookingProperties.longestHold();
        if (hold.compareTo(shortest) < 0 || hold.compareTo(longest) > 0) {
            throw ApplicationException.wrongField(
                    "holdMinutes",
                    "Hold time must be %d to %d minutes".formatted(shortest.toMinutes(), longest.toMinutes()));
        }
    }

    private void requirePossible(List<Instant> startTimes) {
        Instant now = Instant.now();
        Instant latest = now.plus(properties.planAhead());
        List<Instant> impossible = startTimes.stream()
                .filter(start -> !start.isAfter(now) || start.isAfter(latest))
                .toList();
        if (!impossible.isEmpty()) {
            throw new ApplicationException(
                    ErrorCode.INVALID_START_TIME, Map.of("startTimes", impossible, "latest", latest));
        }
    }

    /** The caller holds the exclusive lock on the showtime, so no booking begins after this. */
    private void requireNoBooking(UUID showtimeId) {
        if (bookingRepository.existsByShowtimeId(showtimeId) || seatRepository.existsTaken(showtimeId)) {
            throw new ApplicationException(ErrorCode.SHOWTIME_HAS_BOOKINGS);
        }
    }

    /** Names all mistakes at once, by the entries that have them. */
    private void requireOnePriceForEach(Map<UUID, SeatType> types, List<ChangeShowtimePricesRequest.Price> prices) {
        Set<UUID> missing = new HashSet<>(types.keySet());
        List<String> unknownId = new ArrayList<>();
        List<String> twice = new ArrayList<>();
        List<String> notAllowed = new ArrayList<>();
        for (int i = 0; i < prices.size(); i++) {
            String name = "prices[" + i + "]";
            UUID typeId = prices.get(i).seatTypeId();
            if (!types.containsKey(typeId)) {
                unknownId.add(name);
            } else if (!missing.remove(typeId)) {
                twice.add(name);
            }
            if (!allowedPrices.allows(prices.get(i).price())) {
                notAllowed.add(name);
            }
        }
        Map<String, Object> mistakes = new LinkedHashMap<>();
        if (!missing.isEmpty()) {
            mistakes.put(
                    "missing",
                    types.values().stream()
                            .filter(type -> missing.contains(type.getId()))
                            .map(NamedSeatType::fromEntity)
                            .sorted(Comparator.comparing(NamedSeatType::name).thenComparing(NamedSeatType::id))
                            .toList());
        }
        if (!unknownId.isEmpty()) {
            mistakes.put("unknownId", unknownId);
        }
        if (!twice.isEmpty()) {
            mistakes.put("twice", twice);
        }
        if (!notAllowed.isEmpty()) {
            mistakes.put("priceNotAllowed", notAllowed);
            mistakes.putAll(allowedPrices.limits());
        }
        if (!mistakes.isEmpty()) {
            throw new ApplicationException(ErrorCode.INVALID_PRICES, mistakes);
        }
    }

    /** With the ID, because an old show can have two seat types with the same name. */
    private List<LoggedPrice> forLog(Collection<ShowtimePrice> prices) {
        return prices.stream()
                .map(price -> new LoggedPrice(
                        price.getSeatType().getId(),
                        price.getSeatType().getName(),
                        allowedPrices.of(price.getAmount())))
                .sorted(Comparator.comparing(LoggedPrice::seatTypeId))
                .toList();
    }
}
