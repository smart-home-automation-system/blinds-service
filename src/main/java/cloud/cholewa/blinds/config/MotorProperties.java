package cloud.cholewa.blinds.config;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.convert.DurationUnit;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.time.temporal.ChronoUnit;

/**
 * The check of the motor of a Shelly Gen1 roller after a command (HAS-615). A Gen1 roller counts
 * its position from time, so it reports a move whether its motor works or not; the power it draws
 * while it moves tells them apart (measured 2026-12: 120-180 W working, 21.8 W on 2026-12-15 when
 * the motor of Bedroom window main did not work).
 *
 * @param checkAfter how long after the roller reported the start of a move its status is read - a
 *                   bare number is seconds. Long enough for the motor to draw its power, short
 *                   enough to find a short move still running
 * @param minPower   the least power, in W, of a motor that works
 */
@Validated
@ConfigurationProperties(prefix = "blinds.motor")
public record MotorProperties(
    @NotNull @DurationMin(seconds = 1) @DurationMax(seconds = 10) @DurationUnit(ChronoUnit.SECONDS)
    Duration checkAfter,
    @NotNull @DecimalMin("5") @DecimalMax("100")
    Double minPower
) {
}
