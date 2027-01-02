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
 * only if the message is about wrong data and not about broken SQL or {@code @Version}.
 */
public final class LockSwitchRun {

    private record Try(Place place, List<String> tests) {}

    private static final List<Try> TRIES = List.of(
            new Try(new Place("CancelledShowService.endIfWaiting", ""), List.of("ShowCancellation")),
            new Try(
                    new Place("BookingCreationService.createBooking", "lock_shared"),
                    List.of("Pressure", "Concurrency")),
            new Try(new Place("BookingPaymentService.isDeleted", "users"), List.of("AccountDeletion")));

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
                                String.valueOf(failure.getException())
                                        .replaceAll("\\s+", " ")
                                        .transform(message -> message.substring(0, Math.min(400, message.length()))))));
        return text.toString();
    }
}
