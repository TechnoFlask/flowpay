package io.github.technoflask.flowpay.platform.temporal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.temporal.activity.ActivityExecutionContext;
import io.temporal.activity.ActivityInfo;
import io.temporal.common.interceptors.ActivityInboundCallsInterceptor;
import io.temporal.common.interceptors.ActivityInboundCallsInterceptor.ActivityInput;
import io.temporal.common.interceptors.ActivityInboundCallsInterceptor.ActivityOutput;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.jooq.exception.DataAccessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** One late attempt at a step first scheduled an hour ago, for what the test server can't show. */
@ExtendWith(OutputCaptureExtension.class)
class StuckAttemptTest {

    private static final Instant SCHEDULED = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant STARTED = SCHEDULED.plus(Duration.ofHours(1));

    private final Clock clock = mock(Clock.class);
    private final ActivityInboundCallsInterceptor step =
            mock(ActivityInboundCallsInterceptor.class);
    private final ActivityInput input = mock(ActivityInput.class);

    private ActivityInboundCallsInterceptor watched;

    @BeforeEach
    void anAttemptBegins() {
        ActivityInfo info = mock(ActivityInfo.class);
        when(info.getWorkflowId()).thenReturn("wf");
        when(info.getWorkflowRunId()).thenReturn("run");
        when(info.getActivityId()).thenReturn("a1");
        when(info.getScheduledTimestamp()).thenReturn(SCHEDULED.toEpochMilli());
        when(info.getScheduleToCloseTimeout()).thenReturn(Duration.ZERO);
        when(info.getStartToCloseTimeout()).thenReturn(Duration.ofSeconds(10));
        ActivityExecutionContext context = mock(ActivityExecutionContext.class);
        when(context.getInfo()).thenReturn(info);
        watched = new StuckActivityAlerts(clock).interceptActivity(step);
        watched.init(context);
    }

    /** It returns normally, but Temporal gave it up before and will only try again. */
    @Test
    void anAttemptThatOutlivesItsLimitIsAFailure(CapturedOutput output) {
        when(clock.instant()).thenReturn(STARTED, STARTED.plusSeconds(12));
        when(step.execute(any())).thenReturn(new ActivityOutput("done"));

        watched.execute(input);

        assertThat(output.getAll()).contains("it takes 12 s, longer than its limit of 10 s");
    }

    @Test
    void anAttemptWithinItsLimitTellsNobody(CapturedOutput output) {
        when(clock.instant()).thenReturn(STARTED, STARTED.plusSeconds(2));
        when(step.execute(any())).thenReturn(new ActivityOutput("done"));

        watched.execute(input);

        assertThat(output.getAll()).doesNotContain("is still retried");
    }

    /** ADR-0007: what the database says about a row stays out of the logs. */
    @Test
    void aDatabaseFailuresOwnWordsAreNotLogged(CapturedOutput output) {
        when(clock.instant()).thenReturn(STARTED);
        when(step.execute(any()))
                .thenThrow(
                        new DataAccessException(
                                "insert into top_up",
                                new SQLException("Key (id)=(secret) exists", "23505")));

        assertThatThrownBy(() -> watched.execute(input)).isInstanceOf(DataAccessException.class);

        assertThat(output.getAll())
                .contains("is still retried")
                .contains("23505")
                .doesNotContain("secret")
                .doesNotContain("insert into");
    }
}
