package cloud.cholewa.blinds.service;

import cloud.cholewa.blinds.config.EatonProperties;
import cloud.cholewa.blinds.config.MotorProperties;
import cloud.cholewa.blinds.driver.EatonDriver;
import cloud.cholewa.blinds.model.Blind;
import cloud.cholewa.blinds.model.CommandTarget;
import cloud.cholewa.blinds.model.MotorVerdict;
import cloud.cholewa.blinds.state.BlindStatePoll;
import cloud.cholewa.blinds.state.BlindStateTracker;
import cloud.cholewa.blinds.state.BlindStateTracker.IssuedCommand;
import cloud.cholewa.blinds.state.BlindStateTracker.Unconfirmed;
import cloud.cholewa.commons.notification.NotificationPublisher;
import cloud.cholewa.shelly.model.RollerStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Locale;

//Every command that was sent waits for a report of the device that answers it (HAS-250): a Gen2+
//cover publishes its change at once, so it gets a minute; a Gen1 roller is polled every minute and an
//Eaton actuator may need a status request, so they get two (BlindStateTracker.COMMAND_WINDOW). A
//command nothing answered is a WARN, lastCommandConfirmed false in the reads, the state left as it is;
//the third in a row is an alert - once, until a command of the blind is confirmed or it moves. A blind
//that does not answer at all is left to the availability monitor, which tells of it by itself.
//An Eaton actuator does not always get the 70 status of its movement through (HAS-291): on
//2026-10-16 the kitchen blind closed on a command of the dashboard and only its final stop arrived.
//So after an open or a close, when no movement was reported within confirm-after, the actuator is
//asked for its status once - the answer arrives as the usual status event, and the tracker reads
//it. A request that fails is a WARN and nothing more: the stop at the end of the run still tells
//the direction (BlindStateTracker.decide). The gateway's acknowledgement of the command proves
//nothing here: on that day it took the telegram of the kitchen and the movement was never reported.
//A Gen1 roller counts its position from time, so it reports a move whether its motor works or not (HAS-615): on
//2026-12-15 Bedroom window main reported its morning move and never moved, its motor drawing 21.8 W. So when a Gen1
//roller reports the start of a move a command asked for, its status is read once a few seconds later, and a roller
//still moving below the power of a working motor leaves the command unconfirmed - with an alert on the first such
//move of a run. A roller already at rest, a read that failed or a power not reported is not judged
@Slf4j
@Component
@RequiredArgsConstructor
public class MoveConfirmation {

    static final int ALERT_IN_A_ROW = 3;
    //a notification neither fails nor stalls what it reports on
    static final Duration PUBLISH_TIMEOUT = Duration.ofSeconds(30);

    private final BlindStateTracker blindStateTracker;
    private final EatonDriver eatonDriver;
    private final EatonProperties eatonProperties;
    private final NotificationPublisher notificationPublisher;
    private final BlindStatePoll blindStatePoll;
    private final MotorProperties motorProperties;

    /** Starts the wait for a command that was sent; nothing for one that waits for nothing. */
    public void start(final Blind blind, final IssuedCommand command) {
        if (!command.awaitsConfirmation()) {
            return;
        }
        confirm(blind, command)
            .contextCapture()
            .subscribe(null, e -> log.error("The confirmation of blind {} ({}) ended with an error",
                blind.id(), blind.name(), e));
    }

    Mono<Void> confirm(final Blind blind, final IssuedCommand command) {
        final boolean askEaton = command.expectsMovement();
        final Mono<Void> ask = askEaton
            ? Mono.delay(eatonProperties.confirmAfter())
                .filter(tick -> blindStateTracker.awaitingMovement(blind, command))
                .flatMap(tick -> requestStatus(blind))
            : Mono.empty();
        final Duration rest = askEaton ? command.window().minus(eatonProperties.confirmAfter()) : command.window();

        return ask
            .then(Mono.delay(rest))
            .map(tick -> blindStateTracker.unconfirmed(blind, command))
            .filter(Unconfirmed::reported)
            .flatMap(unconfirmed -> {
                log.warn("Blind {} ({}) reported nothing within {} of the command: unconfirmed ({} in a row), the state left as it is",
                    blind.id(), blind.name(), command.window(), unconfirmed.inARow());
                return unconfirmed.inARow() >= ALERT_IN_A_ROW && !unconfirmed.announced()
                    ? alert(blind, command, unconfirmed.inARow())
                    : Mono.empty();
            });
    }

    /**
     * Checks the motor of a Gen1 roller whose start of a move answered this command (HAS-615), apart from
     * the answer to the device - the roller waits for the answer to its own call before it can be read.
     */
    public void checkMotor(final Blind blind, final IssuedCommand command) {
        motor(blind, command)
            .contextCapture()
            .subscribe(null, e -> log.error("The motor check of blind {} ({}) ended with an error",
                blind.id(), blind.name(), e));
    }

    Mono<Void> motor(final Blind blind, final IssuedCommand command) {
        return Mono.delay(motorProperties.checkAfter())
            .then(Mono.defer(() -> blindStatePoll.readRoller(blind)))
            .map(this::reading)
            .onErrorResume(e -> {
                log.warn("Blind {} ({}) reported the start of a move and did not answer the read of its motor, not judged: {}",
                    blind.id(), blind.name(), e.toString());
                return Mono.empty();
            })
            .defaultIfEmpty(MotorReading.NONE)
            .flatMap(reading -> judged(blind, command, reading));
    }

    private MotorReading reading(final RollerStatus status) {
        return new MotorReading(MotorVerdict.of(status.getState(), status.getPower(), motorProperties.minPower()),
            status.getState(), status.getPower());
    }

    //a replaced command and a motor that worked or could not be judged end here; a motor that did not work is
    //a WARN, and the first of a run an alert
    private Mono<Void> judged(final Blind blind, final IssuedCommand command, final MotorReading reading) {
        log.debug("The motor of blind {} ({}): {}, {} at {} W", blind.id(), blind.name(), reading.verdict(),
            reading.state(), reading.power());
        return Mono.fromSupplier(() -> blindStateTracker.motorChecked(blind, command, reading.verdict()))
            .filter(Unconfirmed::reported)
            .doOnNext(unconfirmed -> log.warn(
                "Blind {} ({}) reported a move on {} by {} with its motor drawing {} W, below {} W: the motor did not work, the command unconfirmed ({} in a row), the position kept as the roller reports it",
                blind.id(), blind.name(), describe(command.target()), command.source(), reading.power(),
                motorProperties.minPower(), unconfirmed.inARow()))
            .filter(unconfirmed -> !unconfirmed.announced())
            .flatMap(unconfirmed -> announce(blind, motorAlertText(blind, command, reading.power()), "Motor"));
    }

    private Mono<Void> requestStatus(final Blind blind) {
        return eatonDriver.requestStatus(blind)
            .doOnSubscribe(subscription -> log.info("Blind {} ({}) reported no movement within {} of the command, its status is asked",
                blind.id(), blind.name(), eatonProperties.confirmAfter()))
            .onErrorResume(e -> {
                log.warn("The status of blind {} ({}) could not be asked: {}", blind.id(), blind.name(), e.toString());
                return Mono.empty();
            });
    }

    private Mono<Void> alert(final Blind blind, final IssuedCommand command, final int inARow) {
        return announce(blind, alertText(blind, command, inARow), "Unconfirmed commands");
    }

    //not announced when the alert fails: the next unconfirmed command tries again. kind names the alert in the log
    private Mono<Void> announce(final Blind blind, final String text, final String kind) {
        return blindStateTracker.status(blind.id()).flatMap(status -> {
            if (Boolean.FALSE.equals(status.reachable())) {
                log.info("Blind {} ({}) does not answer: the availability monitor tells of it, not the {} alert",
                    blind.id(), blind.name(), kind.toLowerCase(Locale.ROOT));
                return Mono.empty();
            }
            return notificationPublisher.publishAlert(text)
                .timeout(PUBLISH_TIMEOUT)
                .doOnSuccess(sent -> {
                    blindStateTracker.unconfirmedAnnounced(blind);
                    log.info("{} notification published: {}", kind, text);
                })
                .onErrorResume(e -> {
                    log.error("{} notification not published, the next unconfirmed command tries again: {}",
                        kind, e.toString());
                    return Mono.empty();
                });
        });
    }

    static String alertText(final Blind blind, final IssuedCommand command, final int inARow) {
        return "The blind " + blind.name() + " (" + blind.room().getValue() + ", " + blind.id() + ") has not confirmed "
            + inARow + " commands in a row: the last one, " + describe(command.target()) + " by " + command.source()
            + ", reported nothing within " + command.window().toMinutes() + " min.";
    }

    static String motorAlertText(final Blind blind, final IssuedCommand command, final Double power) {
        return "The blind " + blind.name() + " (" + blind.room().getValue() + ", " + blind.id() + ") reported a move on "
            + describe(command.target()) + " by " + command.source() + " and did not move: its motor drew " + power
            + " W, which no working motor does.";
    }

    private static String describe(final CommandTarget target) {
        if (target.stop()) {
            return "stop";
        }
        if (target.direction() != null) {
            return target.direction().value();
        }
        return "go to " + target.position();
    }

    //what the read of a roller said of its motor; NONE when it could not be read
    private record MotorReading(MotorVerdict verdict, String state, Double power) {

        static final MotorReading NONE = new MotorReading(MotorVerdict.NOT_JUDGED, null, null);
    }
}
