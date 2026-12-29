package com.g1.cmms.workorders;

import com.g1.cmms.shared.DomainException;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Explicit work-order state machine (ADR-003):
 * REQUESTED -> APPROVED -> SCHEDULED -> IN_PROGRESS <-> ON_HOLD(PARTS|ACCESS) -> COMPLETED -> CLOSED
 * CANCELLED allowed from any state prior to COMPLETED.
 */
public final class WorkOrderStateMachine {

    private static final Map<WorkOrderStatus, Set<WorkOrderStatus>> ALLOWED = new EnumMap<>(WorkOrderStatus.class);

    static {
        ALLOWED.put(WorkOrderStatus.REQUESTED, EnumSet.of(WorkOrderStatus.APPROVED, WorkOrderStatus.CANCELLED));
        ALLOWED.put(WorkOrderStatus.APPROVED, EnumSet.of(WorkOrderStatus.SCHEDULED, WorkOrderStatus.CANCELLED));
        ALLOWED.put(WorkOrderStatus.SCHEDULED, EnumSet.of(WorkOrderStatus.IN_PROGRESS, WorkOrderStatus.CANCELLED));
        ALLOWED.put(
                WorkOrderStatus.IN_PROGRESS,
                EnumSet.of(WorkOrderStatus.ON_HOLD, WorkOrderStatus.COMPLETED, WorkOrderStatus.CANCELLED));
        ALLOWED.put(WorkOrderStatus.ON_HOLD, EnumSet.of(WorkOrderStatus.IN_PROGRESS, WorkOrderStatus.CANCELLED));
        ALLOWED.put(WorkOrderStatus.COMPLETED, EnumSet.of(WorkOrderStatus.CLOSED));
        ALLOWED.put(WorkOrderStatus.CLOSED, EnumSet.noneOf(WorkOrderStatus.class));
        ALLOWED.put(WorkOrderStatus.CANCELLED, EnumSet.noneOf(WorkOrderStatus.class));
    }

    private WorkOrderStateMachine() {}

    public static boolean isAllowed(WorkOrderStatus from, WorkOrderStatus to) {
        return ALLOWED.getOrDefault(from, Set.of()).contains(to);
    }

    public static void validateTransition(WorkOrderStatus from, WorkOrderStatus to, @Nullable HoldReason holdReason) {
        if (!isAllowed(from, to)) {
            throw new DomainException.ConflictException("Invalid work order transition from " + from + " to " + to);
        }
        if (to == WorkOrderStatus.ON_HOLD && holdReason == null) {
            throw new DomainException.ConflictException(
                    "Transition to ON_HOLD requires a holdReason (PARTS or ACCESS)");
        }
    }

    public static Set<WorkOrderStatus> allowedTargets(WorkOrderStatus from) {
        return Set.copyOf(ALLOWED.getOrDefault(from, Set.of()));
    }
}
