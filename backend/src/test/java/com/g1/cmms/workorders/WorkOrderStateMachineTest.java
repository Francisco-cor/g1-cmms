package com.g1.cmms.workorders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.g1.cmms.shared.DomainException;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.Size;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class WorkOrderStateMachineTest {

    static Stream<Arguments> allStatePairs() {
        return Stream.of(WorkOrderStatus.values())
                .flatMap(from -> Stream.of(WorkOrderStatus.values()).map(to -> Arguments.of(from, to)));
    }

    @ParameterizedTest
    @MethodSource("allStatePairs")
    void validatesEveryStatePairExhaustively(WorkOrderStatus from, WorkOrderStatus to) {
        if (WorkOrderStateMachine.isAllowed(from, to)) {
            HoldReason reason = to == WorkOrderStatus.ON_HOLD ? HoldReason.PARTS : null;
            assertThatCode(() -> WorkOrderStateMachine.validateTransition(from, to, reason))
                    .doesNotThrowAnyException();
        } else {
            assertThatThrownBy(() -> WorkOrderStateMachine.validateTransition(from, to, HoldReason.PARTS))
                    .isInstanceOf(DomainException.ConflictException.class);
        }
    }

    @Test
    void onHoldRequiresReason() {
        assertThatThrownBy(() -> WorkOrderStateMachine.validateTransition(
                        WorkOrderStatus.IN_PROGRESS, WorkOrderStatus.ON_HOLD, null))
                .isInstanceOf(DomainException.ConflictException.class);
        assertThatCode(() -> WorkOrderStateMachine.validateTransition(
                        WorkOrderStatus.IN_PROGRESS, WorkOrderStatus.ON_HOLD, HoldReason.ACCESS))
                .doesNotThrowAnyException();
        assertThat(WorkOrderStateMachine.allowedTargets(WorkOrderStatus.REQUESTED))
                .containsExactlyInAnyOrder(WorkOrderStatus.APPROVED, WorkOrderStatus.CANCELLED);
        assertThat(WorkOrderStateMachine.allowedTargets(WorkOrderStatus.CLOSED)).isEmpty();
    }

    @Property(tries = 500)
    void closedWorkOrderAlwaysHasCompletedAt(@ForAll @Size(min = 1, max = 25) List<WorkOrderStatus> attemptedSteps) {
        WorkOrderStatus status = WorkOrderStatus.REQUESTED;
        Instant completedAt = null;
        for (WorkOrderStatus target : attemptedSteps) {
            if (WorkOrderStateMachine.isAllowed(status, target)) {
                HoldReason reason = target == WorkOrderStatus.ON_HOLD ? HoldReason.PARTS : null;
                WorkOrderStateMachine.validateTransition(status, target, reason);
                status = target;
                if (status == WorkOrderStatus.COMPLETED) {
                    completedAt = Instant.now();
                }
            }
        }
        if (status == WorkOrderStatus.CLOSED) {
            assertThat(completedAt).isNotNull();
        }
    }
}
