package cloud.cholewa.blinds.model;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

//HAS-615: measured on the Gen1 rollers of the house in 2026-12 - 120-180 W working, 21.8 W not
class MotorVerdictTest {

    private static final double MIN_POWER = 50;

    //blind 82, 2026-12-15 08:00:28: opening, at 30, and it never moved
    @Test
    void should_find_a_motor_that_did_not_work_in_a_roller_moving_below_the_power() {
        assertThat(MotorVerdict.of("open", 21.8, MIN_POWER)).isEqualTo(MotorVerdict.NOT_WORKED);
        assertThat(MotorVerdict.of("close", 49.9, MIN_POWER)).isEqualTo(MotorVerdict.NOT_WORKED);
        assertThat(MotorVerdict.of("open", 0.0, MIN_POWER)).isEqualTo(MotorVerdict.NOT_WORKED);
    }

    //blind 82, 2026-12-09 08:00:34: the same move with its motor working
    @ParameterizedTest
    @CsvSource({"open, 122.33", "close, 137.0", "open, 50.0", "close, 180.4"})
    void should_find_a_motor_that_worked_in_a_roller_moving_with_the_power(final String state, final double power) {
        assertThat(MotorVerdict.of(state, power, MIN_POWER)).isEqualTo(MotorVerdict.WORKED);
    }

    //a short move, or the limit switch ended a move to where the blind already was
    @Test
    void should_not_judge_a_roller_at_rest() {
        assertThat(MotorVerdict.of("stop", 0.0, MIN_POWER)).isEqualTo(MotorVerdict.NOT_JUDGED);
    }

    @Test
    void should_not_judge_a_roller_that_reported_no_power_or_no_state_it_knows() {
        assertThat(MotorVerdict.of("open", null, MIN_POWER)).isEqualTo(MotorVerdict.NOT_JUDGED);
        assertThat(MotorVerdict.of(null, 21.8, MIN_POWER)).isEqualTo(MotorVerdict.NOT_JUDGED);
        assertThat(MotorVerdict.of("calibrating", 21.8, MIN_POWER)).isEqualTo(MotorVerdict.NOT_JUDGED);
    }
}
