package com.ticketledger.support;

import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;
import org.junit.platform.launcher.listeners.TestExecutionSummary.Failure;

import com.ticketledger.support.LockSwitch.Place;
import com.ticketledger.support.LockSwitch.Strength;

/**
 * Run it with {@code ./gradlew lockSwitch} after a change of locks; words behind {@code --args} choose the places that
 * contain one of them. The tests of each place run once unchanged, and what fails there is not counted again. A change
 * without a failed test is a lock that no test needs. One with a failed test must be read: it counts only if the message
 * is about wrong data and not about broken SQL or {@code @Version}. If no statement was changed, the tests do not reach
 * the place, or the lock has no weaker kind.
 */
public final class LockSwitchRun {

    private static final String LAST_MOMENT = "show.ShowChangeInTheLastMoment";

    private record Try(Place place, List<String> tests) {}

    private static final List<Try> TRIES = List.of(
            // Both locks together: either of them alone keeps two servers apart.
            new Try(new Place("CancelledShowService.endIfWaiting", ""), List.of("show.ShowCancellation")),
            new Try(new Place("BookingCreationService.createBooking", "lock_shared"), List.of("technical.Pressure")),
            new Try(new Place("BookingPaymentService.isDeleted", "users"), List.of("account.AccountDeletion")),
            new Try(
                    new Place("BookingPaymentService.handleLatePayment", "from showtimes"),
                    List.of(LAST_MOMENT, "payment.PaymentFollowUp", "payment.Webhook", "show.ShowCancellation")),
            new Try(
                    new Place("BookingCancellationService.giveTicketBack", "from showtimes"),
                    List.of(LAST_MOMENT, "booking.TicketCancellation")),
            new Try(
                    new Place("BookingCreationService.lockBookableShowtime", "from showtimes"),
                    List.of(LAST_MOMENT, "show.ShowtimeRace", "booking.BookingRace")),
            new Try(
                    new Place("RefundLedger.canTicketComeBack", "from showtimes"),
                    List.of(
                            LAST_MOMENT,
                            "booking.TicketCancellation",
                            "refund.RefundProcessing",
                            "show.ShowCancellation")),
            new Try(
                    new Place("BookingCompletionService.completeIfOver", "from showtimes"),
                    List.of(LAST_MOMENT, "booking.BookingCompletion")),
            new Try(new Place("CheckInService.checkIn", "from showtimes"), List.of("booking.CheckIn")));

    private LockSwitchRun() {}

    public static void main(String[] words) throws ClassNotFoundException {
        var report = new StringBuilder("\n");
        for (Try next : TRIES) {
            String method = next.place().method();
            if (words.length > 0 && Arrays.stream(words).noneMatch(method::contains)) {
                continue;
            }
            TestExecutionSummary unchanged = run(next.tests());
            Set<String> failAnyway =
                    unchanged.getFailures().stream().map(LockSwitchRun::idOf).collect(Collectors.toSet());
            report.append("%n%s %s%n".formatted(method, next.place().sqlPart()))
                    .append(line("unchanged", unchanged, Set.of()));
            for (Strength strength : Strength.values()) {
                LockSwitch.turnOn(next.place(), strength);
                TestExecutionSummary changed = run(next.tests());
                int statements = LockSwitch.turnOff();
                report.append(line("%s, %d statements".formatted(strength, statements), changed, failAnyway));
            }
        }
        System.out.println(report);
        System.exit(0); // The program under test still runs.
    }

    private static TestExecutionSummary run(List<String> tests) throws ClassNotFoundException {
        var request = LauncherDiscoveryRequestBuilder.request();
        for (String test : tests) {
            request.selectors(selectClass(Class.forName("com.ticketledger.integration." + test + "IntegrationTest")));
        }
        var listener = new SummaryGeneratingListener();
        LauncherFactory.create().execute(request.build(), listener);
        return listener.getSummary();
    }

    /** @param known fail without a change too, so they say nothing about the lock */
    private static String line(String name, TestExecutionSummary summary, Set<String> known) {
        List<Failure> news = summary.getFailures().stream()
                .filter(failure -> !known.contains(idOf(failure)))
                .toList();
        var text = new StringBuilder("  %s: %d failed of %d tests, %d skipped, %d aborted, %d s%n"
                .formatted(
                        name,
                        news.size(),
                        summary.getTestsFoundCount(),
                        summary.getTestsSkippedCount(),
                        summary.getTestsAbortedCount(),
                        (summary.getTimeFinished() - summary.getTimeStarted()) / 1000));
        news.forEach(failure -> text.append("    %s: %s%n"
                .formatted(
                        failure.getTestIdentifier().getDisplayName(),
                        shortened(String.valueOf(failure.getException())))));
        return text.toString();
    }

    private static String idOf(Failure failure) {
        return failure.getTestIdentifier().getUniqueId();
    }

    /** Start and end, because a captured log stands between them. */
    private static String shortened(String message) {
        String line = message.replaceAll("\\s+", " ");
        return line.length() <= 400 ? line : line.substring(0, 150) + " ... " + line.substring(line.length() - 250);
    }
}
