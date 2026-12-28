package com.openregistry.backend.statistics;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Set;

/**
 * The filters of one request. Both dates are included, and are days in the caller's own time zone.
 */
public record StatisticsQuery(
    LocalDate from, LocalDate to, ZoneId zone, Set<String> services, Set<String> tasks) {}
