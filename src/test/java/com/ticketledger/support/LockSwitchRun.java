package com.ticketledger.support;

import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import java.util.List;

import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

import com.ticketledger.support.LockSwitch.Place;
import com.ticketledger.support.LockSwitch.Strength;

/**
 * Run it with {@code ./gradlew lockSwitch} after a change of locks; a word behind {@code --args} chooses the places that
 * contain it. A line without a failed test is a lock that no test needs, and a line with one must be read: it counts
 * only if the message is about wrong data and not about broken SQL or {@code @Version}. If no statement was changed, the
 * tests do not reach the place, or the lock has no weaker kind.
 */
public final class LockSwitchRun {

    private static final String LAST_MOMENT = "ShowChangeInTheLastMoment";

    private record Try(Place place, List<String> tests) {}

    private static final List<Try> TRIES = List.of(
            // Both locks together. Without one of them the other still keeps two servers apart, and all tests stay
            // green.
            new Try(new Place("CancelledShowService.endIfWaiting", ""), List.of("ShowCancellation")),
            new Try(new Place("BookingCreationService.createBooking", "lock_shared"), List.of("Pressure")),
            new Try(new Place("BookingPaymentService.isDeleted", "users"), List.of("AccountDeletion")),
            new Try(
                    new Place("BookingPaymentService.handleLatePayment", "from showtimes"),
                    List.of(LAST_MOMENT, "PaymentFollowUp", "Webhook", "ShowCancellation")),
            new Try(
                    new Place("BookingCancellationService.giveTicketBack", "from showtimes"),
                    List.of(LAST_MOMENT, "TicketCancellation")),
            new Try(
                    new Place("BookingCreationService.lockBookableShowtime", "from showtimes"),
                    List.of(LAST_MOMENT, "ShowtimeRace", "Concurrency")),
            new Try(
                    new Place("RefundLedger.canTicketComeBack", "from showtimes"),
                    List.of(LAST_MOMENT, "TicketCancellation", "RefundProcessing", "ShowCancellation")),
            new Try(
                    new Place("BookingCompletionService.completeIfOver", "from showtimes"),
                    List.of(LAST_MOMENT, "BookingCompletion")),
            new Try(new Place("CheckInService.checkIn", "from showtimes"), List.of("CheckIn")));

    private LockSwitchRun() {}

    public static void main(String[] words) throws ClassNotFoundException {
        var report = new StringBuilder("\n");
        for (Try next : TRIES) {
            if (words.length > 0 && !next.place().method().contains(words[0])) {
                continue;
            }
            for (Strength strength : Strength.values()) {
                report.append(run(next, strength));
            }
        }
        System.out.println(report);
        System.exit(0); // The program under test still runs.
    }

    private static String run(Try next, Strength strength) throws ClassNotFoundException {
        var request = LauncherDiscoveryRequestBuilder.request();
        for (String test : next.tests()) {
            request.selectors(selectClass(Class.forName("com.ticketledger.integration." + test + "IntegrationTest")));
        }
        var listener = new SummaryGeneratingListener();
        Launcher launcher = LauncherFactory.create();
        LockSwitch.turnOn(next.place(), strength);
        launcher.execute(request.build(), listener);
        int changed = LockSwitch.turnOff();

        TestExecutionSummary summary = listener.getSummary();
        var text = new StringBuilder("%n%s %s %s: %d statements changed, %d of %d tests failed, %d s%n"
                .formatted(
                        next.place().method(),
                        next.place().sqlPart(),
                        strength,
                        changed,
                        summary.getTestsFailedCount(),
                        summary.getTestsFoundCount(),
                        (summary.getTimeFinished() - summary.getTimeStarted()) / 1000));
        summary.getFailures()
                .forEach(failure -> text.append("    %s: %s%n"
                        .formatted(
                                failure.getTestIdentifier().getDisplayName(),
                                shortened(String.valueOf(failure.getException())))));
        return text.toString();
    }

    /** Start and end, because a captured log stands between them. */
    private static String shortened(String message) {
        String line = message.replaceAll("\\s+", " ");
        return line.length() <= 400 ? line : line.substring(0, 150) + " ... " + line.substring(line.length() - 250);
    }
}
