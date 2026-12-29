package com.g1.cmms.preventive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.g1.cmms.shared.DomainException;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class RruleSchedulerTest {

    @Test
    void previewsWeeklyAndMonthlySchedules() {
        Instant anchor = Instant.parse("2026-01-01T00:00:00Z");
        List<PmPreviewItem> weekly = RruleScheduler.preview(
                anchor,
                "FREQ=WEEKLY;INTERVAL=2",
                Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2026-02-01T00:00:00Z"));
        assertThat(weekly).hasSize(3);
        assertThat(weekly.getFirst().dueKey()).isEqualTo("2026-01-01");
        assertThat(weekly.get(1).dueKey()).isEqualTo("2026-01-15");

        Instant monthlyNext = RruleScheduler.nextAfter(anchor, "FREQ=MONTHLY;INTERVAL=1");
        assertThat(monthlyNext).isEqualTo(Instant.parse("2026-02-01T00:00:00Z"));

        Instant dailyNext = RruleScheduler.nextAfter(anchor, "FREQ=DAILY;INTERVAL=3");
        assertThat(dailyNext).isEqualTo(Instant.parse("2026-01-04T00:00:00Z"));

        // Anchor before 'from' skips earlier dates cleanly
        List<PmPreviewItem> filtered = RruleScheduler.preview(
                anchor,
                "FREQ=DAILY;INTERVAL=1",
                Instant.parse("2026-01-03T00:00:00Z"),
                Instant.parse("2026-01-05T00:00:00Z"));
        assertThat(filtered)
                .extracting(PmPreviewItem::dueKey)
                .containsExactly("2026-01-03", "2026-01-04", "2026-01-05");
    }

    @Test
    void rejectsInvalidRrule() {
        Instant anchor = Instant.parse("2026-01-01T00:00:00Z");
        assertThatThrownBy(() -> RruleScheduler.nextAfter(anchor, ""))
                .isInstanceOf(DomainException.BadRequestException.class);
        assertThatThrownBy(() -> RruleScheduler.nextAfter(anchor, "FREQ=YEARLY"))
                .isInstanceOf(DomainException.BadRequestException.class);
        assertThatThrownBy(() -> RruleScheduler.nextAfter(anchor, "FREQ=DAILY;INTERVAL=0"))
                .isInstanceOf(DomainException.BadRequestException.class);
        assertThatThrownBy(() -> RruleScheduler.nextAfter(anchor, "FREQ=DAILY;INTERVAL=abc"))
                .isInstanceOf(DomainException.BadRequestException.class);
    }
}
