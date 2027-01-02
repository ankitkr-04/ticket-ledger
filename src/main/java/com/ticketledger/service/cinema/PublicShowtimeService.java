package com.ticketledger.service.cinema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.properties.CinemaProperties;
import com.ticketledger.domain.entity.Seat;
import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.entity.Theater;
import com.ticketledger.domain.enums.SeatStatus;
import com.ticketledger.domain.repository.SeatRepository;
import com.ticketledger.domain.repository.SeatRepository.TakenSeat;
import com.ticketledger.domain.repository.ShowtimePriceRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.domain.repository.ShowtimeRepository.Offer;
import com.ticketledger.dto.cinema.SeatRow;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.common.Money;
import com.ticketledger.dto.show.PublicShowtimeResponse;
import com.ticketledger.dto.show.SeatMapResponse;
import com.ticketledger.dto.show.ShowOnSaleResponse;
import com.ticketledger.dto.show.ShowSummary;
import com.ticketledger.dto.show.ShowtimeDetailsResponse.PricedSeatType;
import com.ticketledger.dto.show.TakenSeatsResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.util.Pages;

import lombok.RequiredArgsConstructor;

/** Shows as customers see them. Which ones they may know is decided in {@link ShowtimeRepository}. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PublicShowtimeService {

    private final ShowtimeRepository showtimeRepository;
    private final ShowtimePriceRepository priceRepository;
    private final SeatRepository seatRepository;
    private final ShowtimeQueryService queryService;
    private final AllowedPrices allowedPrices;
    private final CinemaProperties cinemaProperties;

    /**
     * Needs a movie, a theatre or a city.
     *
     * @param from null for now; an earlier time counts as now
     * @param to null for no end
     */
    public ListResponse<ShowOnSaleResponse> list(
            @Nullable UUID movieId,
            @Nullable UUID theaterId,
            @Nullable String city,
            @Nullable Instant from,
            @Nullable Instant to,
            @Nullable String cursor) {
        String wantedCity = PublicCinemaService.filter(city);
        if (movieId == null && theaterId == null && wantedCity.isEmpty()) {
            throw new ApplicationException(
                    ErrorCode.MISSING_REQUEST_PARAMETER, Map.of("oneOf", List.of("movieId", "theaterId", "city")));
        }
        Instant now = Instant.now();
        StartCursor last = StartCursor.parse(cursor);
        List<Showtime> found = showtimeRepository.findPageOnSale(
                movieId,
                theaterId,
                wantedCity,
                now,
                from == null ? now : StartCursor.sensible(from),
                to == null ? StartCursor.LAST_TIME : StartCursor.sensible(to),
                last.start(),
                last.id(),
                Pages.LIMIT);
        Map<UUID, Offer> offers = showtimeRepository
                .findOffers(found.stream().map(Showtime::getId).toList())
                .stream()
                .collect(Collectors.toMap(Offer::showtimeId, Function.identity()));
        return Pages.answerWithCursor(
                found, show -> new StartCursor(show.getStartTime(), show.getId()).text(), show -> {
                    Offer offer = Objects.requireNonNull(offers.get(show.getId()));
                    return new ShowOnSaleResponse(
                            ShowSummary.fromEntity(show),
                            money(offer.lowestPrice()),
                            money(offer.highestPrice()),
                            offer.freeSeats());
                });
    }

    /** All queries see the same moment, so numbers and prices fit together. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PublicShowtimeResponse find(UUID showtimeId) {
        Showtime show = known(showtimeId);
        List<PricedSeatType> types = priceRepository.findWithTypeOfShowtime(showtimeId).stream()
                .map(price -> new PricedSeatType(
                        price.getSeatType().getId(),
                        price.getSeatType().getName(),
                        allowedPrices.of(price.getAmount())))
                .sorted(Comparator.comparing(PricedSeatType::name).thenComparing(PricedSeatType::id))
                .toList();
        long freeSeats =
                showtimeRepository.findOffers(List.of(showtimeId)).getFirst().freeSeats();
        Theater theater = show.getScreen().getTheater();
        return new PublicShowtimeResponse(
                ShowSummary.fromEntity(show),
                types,
                freeSeats,
                show.isBookable(),
                show.isCancelled(),
                cinemaProperties.maxSeatsPerCustomerOf(theater),
                cinemaProperties.cancelBeforeOf(theater).toSeconds());
    }

    /** All queries see the same moment, so each seat finds its type in the list. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SeatMapResponse seatMap(UUID showtimeId) {
        known(showtimeId);
        List<Seat> seats = seatRepository.findOfShowtime(showtimeId);
        List<PricedSeatType> types = queryService.seatTypes(showtimeId, seats);
        return new SeatMapResponse(
                types, SeatRow.of(seats, types.stream().map(PricedSeatType::id).toList(), seat -> null));
    }

    public TakenSeatsResponse takenSeats(UUID showtimeId) {
        List<TakenSeat> taken = seatRepository.findTaken(showtimeId);
        if (taken.isEmpty()) {
            throw notFound(showtimeId);
        }
        // Nobody may learn that a seat is blocked: it would show what the cinema keeps for itself.
        return new TakenSeatsResponse(
                names(taken, List.of(SeatStatus.HELD)),
                names(taken, List.of(SeatStatus.SOLD, SeatStatus.BLOCKED)),
                cinemaProperties.seatMapPollAfter().toMillis());
    }

    private static List<String> names(List<TakenSeat> taken, List<SeatStatus> wanted) {
        return taken.stream()
                .filter(seat -> seat.status() != null && wanted.contains(seat.status()))
                .map(seat -> seat.row() + seat.number())
                .toList();
    }

    private Showtime known(UUID showtimeId) {
        return showtimeRepository.findKnownToCustomers(showtimeId).orElseThrow(() -> notFound(showtimeId));
    }

    private static ApplicationException notFound(UUID showtimeId) {
        return new ApplicationException(ErrorCode.SHOWTIME_NOT_FOUND, Map.of("showtimeId", showtimeId));
    }

    private @Nullable Money money(@Nullable BigDecimal amount) {
        return amount == null ? null : allowedPrices.of(amount);
    }
}
