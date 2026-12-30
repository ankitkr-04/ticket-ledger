package com.ticketledger.service.cinema;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.Seat;
import com.ticketledger.domain.entity.SeatType;
import com.ticketledger.domain.entity.ShowtimePrice;
import com.ticketledger.domain.repository.SeatRepository;
import com.ticketledger.domain.repository.ShowtimePriceRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.domain.repository.ShowtimeRepository.Summary;
import com.ticketledger.dto.ListResponse;
import com.ticketledger.dto.SeatRow;
import com.ticketledger.dto.ShowtimeDetailsResponse;
import com.ticketledger.dto.ShowtimeDetailsResponse.PricedSeatType;
import com.ticketledger.dto.ShowtimeResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.util.Pages;

import lombok.RequiredArgsConstructor;

/** Shows as admins see them: drafts and paused ones too, and which seats are held or sold. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ShowtimeQueryService {

    private static final Instant FIRST_TIME = Instant.EPOCH;
    private static final Instant LAST_TIME = Instant.parse("9999-12-31T23:59:59Z");

    private final ShowtimeRepository showtimeRepository;
    private final ShowtimePriceRepository priceRepository;
    private final SeatRepository seatRepository;
    private final AllowedPrices allowedPrices;

    /** Where a page ends: at a start time and, because several shows can begin together, an ID. */
    private record Cursor(Instant start, UUID id) {

        private static final Cursor BEFORE_ALL = new Cursor(FIRST_TIME, new UUID(0, 0));

        static Cursor parse(@Nullable String text) {
            if (text == null) {
                return BEFORE_ALL;
            }
            try {
                int middle = text.indexOf('_');
                return new Cursor(
                        sensible(Instant.parse(text.substring(0, Math.max(middle, 0)))),
                        UUID.fromString(text.substring(middle + 1)));
            } catch (DateTimeException | IllegalArgumentException e) {
                throw new ApplicationException(ErrorCode.API_ERROR, "Wrong cursor", e);
            }
        }

        static String after(Summary show) {
            return show.startTime() + "_" + show.id();
        }
    }

    /**
     * @param from null for now
     * @param to null for no end
     */
    public ListResponse<ShowtimeResponse> list(
            UUID theaterId, @Nullable Instant from, @Nullable Instant to, @Nullable String cursor) {
        Cursor last = Cursor.parse(cursor);
        List<Summary> found = showtimeRepository.findPage(
                theaterId,
                from == null ? Instant.now() : sensible(from),
                to == null ? LAST_TIME : sensible(to),
                last.start(),
                last.id(),
                Pages.LIMIT);
        return Pages.answerWithCursor(found, Cursor::after, ShowtimeResponse::of);
    }

    /** Java knows years that PostgreSQL cannot save. */
    private static Instant sensible(Instant time) {
        if (time.isBefore(FIRST_TIME) || time.isAfter(LAST_TIME)) {
            throw new ApplicationException(ErrorCode.API_ERROR, Map.of("earliest", FIRST_TIME, "latest", LAST_TIME));
        }
        return time;
    }

    /** All queries see the same moment, so numbers, prices and seats fit together. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ShowtimeDetailsResponse find(UUID showtimeId) {
        ShowtimeResponse showtime = summary(showtimeId);
        Map<UUID, BigDecimal> prices = priceRepository.findOfShowtime(showtimeId).stream()
                .collect(Collectors.toMap(price -> price.getSeatType().getId(), ShowtimePrice::getAmount));
        List<Seat> seats = seatRepository.findOfShowtime(showtimeId);
        List<PricedSeatType> types = seats.stream()
                .map(Seat::getSeatType)
                .distinct()
                .sorted(Comparator.comparing(SeatType::getName).thenComparing(SeatType::getId))
                .map(type -> {
                    BigDecimal amount = prices.get(type.getId());
                    return new PricedSeatType(
                            type.getId(), type.getName(), amount == null ? null : allowedPrices.of(amount));
                })
                .toList();
        return new ShowtimeDetailsResponse(
                showtime,
                types,
                SeatRow.of(seats, types.stream().map(PricedSeatType::id).toList(), Seat::getStatus));
    }

    ShowtimeResponse summary(UUID showtimeId) {
        return summaries(List.of(showtimeId)).getFirst();
    }

    List<ShowtimeResponse> summaries(Collection<UUID> showtimeIds) {
        return showtimeRepository.findSummaries(showtimeIds).stream()
                .map(ShowtimeResponse::of)
                .toList();
    }
}
