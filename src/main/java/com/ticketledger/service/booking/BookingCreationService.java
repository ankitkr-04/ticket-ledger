package com.ticketledger.service.booking;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.annotation.BusinessMetric;
import com.ticketledger.config.properties.BookingProperties;
import com.ticketledger.config.properties.CinemaProperties;
import com.ticketledger.config.properties.PaymentProperties;
import com.ticketledger.domain.base.PlacedSeat;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.BookingSeat;
import com.ticketledger.domain.entity.IdempotencyKey;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.entity.Seat;
import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.entity.ShowtimePrice;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.enums.SeatStatus;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.BookingSeatRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.domain.repository.SeatRepository;
import com.ticketledger.domain.repository.ShowtimePriceRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.booking.BookingResponse;
import com.ticketledger.dto.booking.CreateBookingRequest;
import com.ticketledger.dto.common.Money;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.context.BookingRequestContext;
import com.ticketledger.service.context.IdempotencyService;
import com.ticketledger.util.Constraints;
import com.ticketledger.util.CryptoUtil;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class BookingCreationService {

    private static final String ONE_HOLD = "uq_bookings_one_hold";

    private final SeatRepository seatRepository;
    private final BookingRepository bookingRepository;
    private final ShowtimeRepository showtimeRepository;
    private final UserRepository userRepository;
    private final PaymentRepository paymentRepository;
    private final BookingSeatRepository bookingSeatRepository;
    private final ShowtimePriceRepository priceRepository;

    private final BookingProperties bookingProperties;
    private final CinemaProperties cinemaProperties;
    private final PaymentProperties paymentProperties;

    private final IdempotencyService idempotencyService;
    private final JsonMapper jsonMapper;
    private final BookingRequestContext requestContext;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    @Retryable(
            includes = PessimisticLockingFailureException.class,
            maxRetries = 3,
            delay = 100,
            jitter = 50,
            multiplier = 2)
    @BusinessMetric(name = "business.booking.attempt")
    public BookingResponse createBooking(CreateBookingRequest request, UUID userId, UUID idempotencyKey) {
        setTheaterContext(request.showtimeId());

        String requestHash = requestHash(request, userId);
        if (!idempotencyService.lock(idempotencyKey, userId, requestHash)) {
            return storedResponse(idempotencyKey);
        }

        bookingRepository.lockCustomerInShow(userId, request.showtimeId());
        // After the lock above. The other way round, two requests of one customer and an admin could wait in a circle.
        showtimeRepository.queueForBooking(request.showtimeId());
        Showtime showtime = lockBookableShowtime(request.showtimeId());
        requireSameStart(showtime, request.expected().startTime());
        requireNoUnpaidBooking(userId, showtime);
        requireWithinLimit(userId, showtime, request.seats().size());
        List<Seat> seats = lockFreeSeats(showtime, request.seats());
        Map<Seat, BigDecimal> prices = pricesOf(showtime, seats);
        Money total = totalOf(prices);
        requireSameTotal(total, request.expected().total());

        seats.forEach(seat -> seat.setStatus(SeatStatus.HELD));
        Booking booking = createAndSaveBooking(verifyUser(userId), showtime);
        List<BookingSeat> bookingSeats = bookingSeatRepository.saveAll(prices.entrySet().stream()
                .map(seat -> new BookingSeat(booking, seat.getKey(), seat.getValue()))
                .toList());
        Payment payment = createPendingPayment(booking, total);

        BookingResponse response =
                BookingResponse.of(payment, bookingSeats, null, cinemaProperties.cancellableUntil(showtime));
        saveIdempotencyResponse(idempotencyKey, response);

        return response;
    }

    private void setTheaterContext(UUID showtimeId) {
        showtimeRepository.findTheaterIdOfVisible(showtimeId).ifPresent(requestContext::setTheaterId);
    }

    /** Locked before the seats, so that the showtime cannot be paused between this check and our commit. */
    private Showtime lockBookableShowtime(UUID showtimeId) {
        Showtime showtime = showtimeRepository
                .findByIdWithSharedLock(showtimeId)
                .orElseThrow(
                        () -> new ApplicationException(ErrorCode.SHOWTIME_NOT_FOUND, Map.of("showtimeId", showtimeId)));

        showtime.checkBookable();
        return showtime;
    }

    private static void requireSameStart(Showtime showtime, Instant expected) {
        if (!showtime.getStartTime().equals(expected)) {
            throw new ApplicationException(ErrorCode.SHOW_CHANGED, Map.of("startTime", showtime.getStartTime()));
        }
    }

    private void requireNoUnpaidBooking(UUID userId, Showtime showtime) {
        bookingRepository.findUnpaid(userId, showtime.getId()).ifPresent(unpaid -> {
            throw new ApplicationException(ErrorCode.UNPAID_BOOKING_EXISTS, Map.of("bookingId", unpaid));
        });
    }

    private void requireWithinLimit(UUID userId, Showtime showtime, int wanted) {
        // Loads the movie, the screen and the theatre of this show in one query. The answer needs them too.
        showtimeRepository.findWithMovieAndTheater(List.of(showtime.getId()));
        int maximum =
                cinemaProperties.maxSeatsPerCustomerOf(showtime.getScreen().getTheater());
        int alreadyYours = bookingRepository.countSeatsOf(userId, showtime.getId());
        if (alreadyYours + wanted > maximum) {
            throw new ApplicationException(
                    ErrorCode.TOO_MANY_SEATS, Map.of("maximum", maximum, "alreadyYours", alreadyYours));
        }
    }

    private List<Seat> lockFreeSeats(Showtime showtime, List<String> names) {
        List<Seat> seats = seatRepository.lockNamed(showtime.getId(), names);
        Set<String> known = seats.stream().map(Seat::getName).collect(Collectors.toSet());
        List<String> unknown =
                names.stream().filter(name -> !known.contains(name)).toList();
        if (!unknown.isEmpty()) {
            throw new ApplicationException(ErrorCode.SEATS_NOT_FOUND, Map.of("seats", unknown));
        }
        List<String> taken = seats.stream()
                .filter(seat -> seat.getStatus() != SeatStatus.AVAILABLE)
                .sorted(PlacedSeat.BY_NAME)
                .map(Seat::getName)
                .toList();
        if (!taken.isEmpty()) {
            throw new ApplicationException(ErrorCode.SEAT_ALREADY_BOOKED, Map.of("seats", taken));
        }
        return seatRepository.findWithType(seats.stream().map(Seat::getId).toList());
    }

    /** Reads them under the shared lock on the showtime, and whoever changes a price takes the exclusive one. */
    private Map<Seat, BigDecimal> pricesOf(Showtime showtime, List<Seat> seats) {
        Map<UUID, BigDecimal> prices = priceRepository.findOfShowtime(showtime.getId()).stream()
                .collect(Collectors.toMap(price -> price.getSeatType().getId(), ShowtimePrice::getAmount));
        Map<Seat, BigDecimal> pricesOfSeats = new LinkedHashMap<>();
        for (Seat seat : seats) {
            BigDecimal price = prices.get(seat.getSeatType().getId());
            if (price == null) {
                throw new IllegalStateException("Showtime is on sale without a price for seat " + seat.getId());
            }
            pricesOfSeats.put(seat, price);
        }
        return pricesOfSeats;
    }

    private Money totalOf(Map<Seat, BigDecimal> prices) {
        return new Money(
                prices.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add),
                bookingProperties.currency().getCurrencyCode());
    }

    private static void requireSameTotal(Money total, Money expected) {
        if (total.amount().compareTo(expected.amount()) != 0
                || !total.currency().equals(expected.currency())) {
            throw new ApplicationException(ErrorCode.PRICE_CHANGED, Map.of("total", total));
        }
    }

    private User verifyUser(UUID userId) {
        return userRepository
                .findById(userId)
                .orElseThrow(() -> new ApplicationException(ErrorCode.USER_NOT_FOUND, Map.of("userId", userId)));
    }

    private Booking createAndSaveBooking(User user, Showtime showtime) {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(bookingProperties.holdOf(showtime));

        Booking booking = new Booking();
        booking.setUser(user);
        booking.setShowtime(showtime);
        booking.setStatus(BookingStatus.HELD);
        booking.setLockedUntil(expiresAt);
        // Nobody gets here twice at once, because of the lock on the customer. The index holds also without it.
        try {
            return bookingRepository.saveAndFlush(booking);
        } catch (DataIntegrityViolationException e) {
            throw Constraints.isRefusedBy(ONE_HOLD, e) ? new ApplicationException(ErrorCode.UNPAID_BOOKING_EXISTS) : e;
        }
    }

    private void saveIdempotencyResponse(UUID idempotencyKey, BookingResponse response) {
        idempotencyService.saveResponse(idempotencyKey, HttpStatus.CREATED.value(), jsonMapper.valueToTree(response));
    }

    /**
     * Tells whether two requests with the same idempotency key ask for the same thing. Built by hand, because
     * the servers must agree on it: JSON of a map has a different order in every JVM. Add new request fields here.
     */
    static String requestHash(CreateBookingRequest request, UUID userId) {
        CreateBookingRequest.Expected expected = request.expected();
        return CryptoUtil.sha256(String.join(
                "|",
                userId.toString(),
                request.showtimeId().toString(),
                request.seats().stream().sorted().collect(Collectors.joining(",")),
                expected.startTime().toString(),
                // 250 and 250.00 are the same. Not as a plain number: 1E+999999999 would fill the memory.
                expected.total().amount().stripTrailingZeros().toString(),
                expected.total().currency()));
    }

    private BookingResponse storedResponse(UUID idempotencyKey) {
        JsonNode body = idempotencyService
                .findKey(idempotencyKey)
                .map(IdempotencyKey::getResponseBody)
                .orElseThrow();
        return jsonMapper.treeToValue(body, BookingResponse.class);
    }

    private Payment createPendingPayment(Booking booking, Money total) {
        Payment payment = new Payment();
        payment.setBooking(booking);
        payment.setAmount(total.amount());
        payment.setCurrency(total.currency());
        payment.setProvider(paymentProperties.provider());
        payment.setStatus(PaymentStatus.PENDING);
        return paymentRepository.save(payment);
    }
}
