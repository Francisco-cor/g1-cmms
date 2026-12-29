package com.g1.cmms.preventive;

import com.g1.cmms.shared.DomainException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/** Lightweight RFC 5545 RRULE subset parser supporting FREQ=DAILY|WEEKLY|MONTHLY and INTERVAL=n. */
public final class RruleScheduler {

    private RruleScheduler() {}

    public static Instant nextAfter(Instant base, String rrule) {
        Rule rule = parse(rrule);
        LocalDate date = base.atZone(ZoneOffset.UTC).toLocalDate();
        LocalDate next = switch (rule.freq()) {
            case "DAILY" -> date.plusDays(rule.interval());
            case "WEEKLY" -> date.plusWeeks(rule.interval());
            case "MONTHLY" -> date.plusMonths(rule.interval());
            default -> throw new DomainException.BadRequestException("Unsupported RRULE FREQ: " + rule.freq());
        };
        return next.atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    public static List<PmPreviewItem> preview(Instant startAnchor, String rrule, Instant from, Instant to) {
        parse(rrule); // validate
        List<PmPreviewItem> items = new ArrayList<>();
        Instant cursor = startAnchor;
        int guard = 0;
        while (!cursor.isAfter(to) && guard < 366) {
            if (!cursor.isBefore(from)) {
                String dueKey = cursor.atZone(ZoneOffset.UTC).toLocalDate().toString();
                items.add(new PmPreviewItem(dueKey, cursor));
            }
            cursor = nextAfter(cursor, rrule);
            guard++;
        }
        return items;
    }

    private record Rule(String freq, int interval) {}

    private static Rule parse(String rrule) {
        if (rrule == null || rrule.isBlank()) {
            throw new DomainException.BadRequestException("RRULE is required for CALENDAR PM plan");
        }
        String freq = null;
        int interval = 1;
        for (String part : rrule.toUpperCase().split(";")) {
            String[] kv = part.trim().split("=", 2);
            if (kv.length != 2) {
                continue;
            }
            if ("FREQ".equals(kv[0])) {
                freq = kv[1].trim();
            } else if ("INTERVAL".equals(kv[0])) {
                try {
                    interval = Integer.parseInt(kv[1].trim());
                } catch (NumberFormatException ex) {
                    throw new DomainException.BadRequestException("Invalid RRULE INTERVAL: " + kv[1]);
                }
            }
        }
        if (freq == null || !List.of("DAILY", "WEEKLY", "MONTHLY").contains(freq) || interval < 1) {
            throw new DomainException.BadRequestException("Invalid RRULE: " + rrule);
        }
        return new Rule(freq, interval);
    }
}
