package io.github.akbyk.morningprint.source;

import biweekly.Biweekly;
import biweekly.ICalendar;
import biweekly.component.VEvent;
import biweekly.io.TimezoneAssignment;
import biweekly.io.TimezoneInfo;
import biweekly.util.ICalDate;
import biweekly.util.com.google.ical.compat.javautil.DateIterator;
import io.github.akbyk.morningprint.config.BriefProperties;
import io.github.akbyk.morningprint.model.CalendarEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;

/**
 * Reads Google Calendar through each calendar's "Secret address in iCal format".
 * That avoids OAuth entirely: the secret URL is the credential, so keep it in an env var.
 *
 * Handles single events, all-day and multi-day events, recurring events (RRULE/RDATE/EXDATE),
 * edited single occurrences of a recurring event (RECURRENCE-ID) and cancelled events.
 */
@Component
public class CalendarClient {

    private static final Logger log = LoggerFactory.getLogger(CalendarClient.class);
    private static final long DAY_MS = 24L * 60 * 60 * 1000;

    private final BriefProperties props;
    private final RestClient http = RestClient.create();

    public CalendarClient(BriefProperties props) {
        this.props = props;
    }

    public List<BriefProperties.Calendar.Feed> feeds() {
        if (props.calendar() == null || props.calendar().feeds() == null) return List.of();
        return props.calendar().feeds().stream()
                .filter(f -> f.url() != null && !f.url().isBlank())
                .toList();
    }

    public List<CalendarEvent> fetch(LocalDate date) {
        List<CalendarEvent> all = new ArrayList<>();
        for (BriefProperties.Calendar.Feed feed : feeds()) {
            // URI.create keeps Google's already-encoded URL (it contains %40) from being encoded twice.
            String ics = http.get().uri(URI.create(feed.url().trim())).retrieve().body(String.class);
            if (ics == null || ics.isBlank()) {
                throw new IllegalStateException("Empty calendar feed: " + feed.name());
            }
            for (ICalendar cal : Biweekly.parse(ics).all()) {
                all.addAll(eventsOn(cal, date, props.zone(), feed.name()));
            }
        }
        all.sort(Comparator
                .comparing((CalendarEvent e) -> !e.allDay())
                .thenComparing(CalendarEvent::start)
                .thenComparing(CalendarEvent::title, Comparator.nullsLast(Comparator.naturalOrder())));
        return all;
    }

    /** Package-private so it can be unit tested with a static .ics string. */
    static List<CalendarEvent> eventsOn(ICalendar cal, LocalDate date, ZoneId zone, String calendarName) {
        TimezoneInfo tzInfo = cal.getTimezoneInfo();
        long windowStart = date.atStartOfDay(zone).toInstant().toEpochMilli();
        long windowEnd = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();

        // Pass 1: single occurrences that were edited or cancelled hide the original occurrence.
        Set<String> overridden = new HashSet<>();
        for (VEvent e : cal.getEvents()) {
            if (e.getRecurrenceId() != null && e.getRecurrenceId().getValue() != null && e.getUid() != null) {
                overridden.add(key(e.getUid().getValue(), e.getRecurrenceId().getValue()));
            }
        }

        List<CalendarEvent> result = new ArrayList<>();
        for (VEvent e : cal.getEvents()) {
            try {
                if (e.getDateStart() == null || e.getDateStart().getValue() == null) continue;
                if (e.getStatus() != null && "CANCELLED".equalsIgnoreCase(e.getStatus().getValue())) continue;

                ICalDate start = e.getDateStart().getValue();
                boolean allDay = !start.hasTime();
                String uid = e.getUid() == null ? null : e.getUid().getValue();
                boolean recurring = e.getRecurrenceId() == null
                        && (e.getRecurrenceRule() != null || !e.getRecurrenceDates().isEmpty());

                if (allDay) {
                    // Date-only values are parsed and iterated in the JVM default time zone, consistently.
                    ZoneId local = ZoneId.systemDefault();
                    LocalDate first = toLocalDate(start, local);
                    long days = 1;
                    if (e.getDateEnd() != null && e.getDateEnd().getValue() != null) {
                        days = Math.max(1, ChronoUnit.DAYS.between(first, toLocalDate(e.getDateEnd().getValue(), local)));
                    }
                    List<LocalDate> occurrences = new ArrayList<>();
                    if (recurring) {
                        DateIterator it = e.getDateIterator(TimeZone.getDefault());
                        it.advanceTo(Date.from(date.minusDays(days).atStartOfDay(local).toInstant()));
                        for (int guard = 0; it.hasNext() && guard < 500; guard++) {
                            LocalDate d = toLocalDate(it.next(), local);
                            if (d.isAfter(date)) break;
                            occurrences.add(d);
                        }
                    } else {
                        occurrences.add(first);
                    }
                    for (LocalDate d : occurrences) {
                        boolean covers = !d.isAfter(date) && d.plusDays(days).isAfter(date);
                        if (covers && (!recurring || uid == null || !overridden.contains(uid + "|" + d))) {
                            result.add(new CalendarEvent(text(e.getSummary() == null ? null : e.getSummary().getValue()),
                                    d.atStartOfDay(), d.plusDays(days).atStartOfDay(), true,
                                    e.getLocation() == null ? null : e.getLocation().getValue(), calendarName));
                        }
                    }
                } else {
                    long duration = 0;
                    if (e.getDateEnd() != null && e.getDateEnd().getValue() != null) {
                        duration = Math.max(0, e.getDateEnd().getValue().getTime() - start.getTime());
                    } else if (e.getDuration() != null && e.getDuration().getValue() != null) {
                        duration = e.getDuration().getValue().toMillis();
                    }
                    List<Long> occurrences = new ArrayList<>();
                    if (recurring) {
                        TimezoneAssignment tz = tzInfo.getTimezone(e.getDateStart());
                        TimeZone iterZone = tz != null ? tz.getTimeZone() : TimeZone.getTimeZone("UTC");
                        DateIterator it = e.getDateIterator(iterZone);
                        it.advanceTo(new Date(windowStart - duration - DAY_MS));
                        for (int guard = 0; it.hasNext() && guard < 500; guard++) {
                            long t = it.next().getTime();
                            if (t >= windowEnd) break;
                            occurrences.add(t);
                        }
                    } else {
                        occurrences.add(start.getTime());
                    }
                    for (long t : occurrences) {
                        long end = t + duration;
                        boolean overlaps = t < windowEnd && (end > windowStart || (duration == 0 && t >= windowStart));
                        if (overlaps && (!recurring || uid == null || !overridden.contains(uid + "|" + t))) {
                            result.add(new CalendarEvent(text(e.getSummary() == null ? null : e.getSummary().getValue()),
                                    Instant.ofEpochMilli(t).atZone(zone).toLocalDateTime(),
                                    Instant.ofEpochMilli(end).atZone(zone).toLocalDateTime(),
                                    false,
                                    e.getLocation() == null ? null : e.getLocation().getValue(), calendarName));
                        }
                    }
                }
            } catch (RuntimeException ex) {
                // One odd event shouldn't wipe out the whole calendar.
                log.warn("Skipping unparseable event {}: {}", e.getUid() == null ? "?" : e.getUid().getValue(), ex.toString());
            }
        }
        return result;
    }

    private static String key(String uid, ICalDate recurrenceId) {
        return recurrenceId.hasTime()
                ? uid + "|" + recurrenceId.getTime()
                : uid + "|" + toLocalDate(recurrenceId, ZoneId.systemDefault());
    }

    private static LocalDate toLocalDate(Date d, ZoneId zone) {
        return Instant.ofEpochMilli(d.getTime()).atZone(zone).toLocalDate();
    }

    private static String text(String s) {
        return s == null || s.isBlank() ? "(no title)" : s.strip();
    }
}
