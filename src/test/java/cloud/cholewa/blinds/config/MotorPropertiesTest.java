package cloud.cholewa.blinds.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

//application.yaml as the profiles read it (HAS-615)
class MotorPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
        .withInitializer(context -> context.getEnvironment().getPropertySources()
            .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME))
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(Properties.class);

    @Test
    void should_read_the_motor_three_seconds_after_the_start_and_take_50_w_for_a_working_one() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home")
            .run(context -> {
                assertThat(context.getBean(MotorProperties.class).checkAfter()).isEqualTo(Duration.ofSeconds(3));
                assertThat(context.getBean(MotorProperties.class).minPower()).isEqualTo(50.0);
            });
    }

    //without the unit a bare number would bind as milliseconds: the read would beat the motor
    @Test
    void should_read_a_bare_number_as_seconds() {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", "blinds.motor.check-after=5")
            .run(context -> assertThat(context.getBean(MotorProperties.class).checkAfter())
                .isEqualTo(Duration.ofSeconds(5)));
    }

    //before a second the motor may not draw its power yet; after ten a short move is over
    @ParameterizedTest
    @ValueSource(strings = {
        "blinds.motor.check-after=0",
        "blinds.motor.check-after=500ms",
        "blinds.motor.check-after=3000",
        "blinds.motor.check-after=11s",
        "blinds.motor.check-after="
    })
    void should_not_start_with_a_wait_out_of_bounds(final String checkAfter) {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", checkAfter)
            .run(context -> assertThat(context).hasFailed());
    }

    //a threshold no motor falls below finds nothing; one above a working motor finds every move
    @ParameterizedTest
    @ValueSource(strings = {
        "blinds.motor.min-power=4.9",
        "blinds.motor.min-power=100.1",
        "blinds.motor.min-power=",
        "blinds.motor.min-power=fifty"
    })
    void should_not_start_with_a_power_out_of_bounds(final String minPower) {
        contextRunner
            .withPropertyValues("spring.profiles.active=home", minPower)
            .run(context -> assertThat(context).hasFailed());
    }

    @Configuration
    @EnableConfigurationProperties(MotorProperties.class)
    static class Properties {
    }
}
