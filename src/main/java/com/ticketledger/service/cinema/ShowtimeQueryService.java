package com.ticketledger.service.cinema;

import java.math.BigDecimal;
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
import com.ticketledger.dto.cinema.SeatRow;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.show.ShowtimeDetailsResponse;
import com.ticketledger.dto.show.ShowtimeDetailsResponse.PricedSeatType;
import com.ticketledger.dto.show.ShowtimeResponse;
import com.ticketledger.util.Pages;

import lombok.RequiredArgsConstructor;

/** Shows as admins see them: drafts and paused ones too, and which seats are held or sold. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ShowtimeQueryService {

    private final ShowtimeRepository showtimeRepository;
    private final ShowtimePriceRepository priceRepository;
    private final SeatRepository seatRepository;
    private final AllowedPrices allowedPrices;

    /**
     * @param from null for now
     * @param to null for no end
     */
    public ListResponse<ShowtimeResponse> list(
            UUID theaterId, @Nullable Instant from, @Nullable Instant to, @Nullable String cursor) {
        StartCursor last = StartCursor.parse(cursor);
        List<Summary> found = showtimeRepository.findPage(
                theaterId,
                from == null ? Instant.now() : StartCursor.sensible(from),
                to == null ? StartCursor.LAST_TIME : StartCursor.sensible(to),
                last.start(),
                last.id(),
                Pages.LIMIT);
        return Pages.answerWithCursor(
                found, show -> new StartCursor(show.startTime(), show.id()).text(), ShowtimeResponse::of);
    }

    /** All queries see the same moment, so numbers, prices and seats fit together. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ShowtimeDetailsResponse find(UUID showtimeId) {
        ShowtimeResponse showtime = summary(showtimeId);
        List<Seat> seats = seatRepository.findOfShowtime(showtimeId);
        List<PricedSeatType> types = seatTypes(showtimeId, seats);
        return new ShowtimeDetailsResponse(
                showtime,
                types,
                SeatRow.of(seats, types.stream().map(PricedSeatType::id).toList(), Seat::getStatus));
    }

    /** The types that these seats of a show have, by name, with what they cost there. */
    List<PricedSeatType> seatTypes(UUID showtimeId, List<Seat> seats) {
        Map<UUID, BigDecimal> prices = priceRepository.findOfShowtime(showtimeId).stream()
                .collect(Collectors.toMap(price -> price.getSeatType().getId(), ShowtimePrice::getAmount));
        return seats.stream()
                .map(Seat::getSeatType)
                .distinct()
                .sorted(Comparator.comparing(SeatType::getName).thenComparing(SeatType::getId))
                .map(type -> {
                    BigDecimal amount = prices.get(type.getId());
                    return new PricedSeatType(
                            type.getId(), type.getName(), amount == null ? null : allowedPrices.of(amount));
                })
                .toList();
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
