package io.github.akbyk.morningprint.source;

import biweekly.Biweekly;
import biweekly.ICalendar;
import io.github.akbyk.morningprint.model.CalendarEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;

class CalendarClientTest {

    private static final ZoneId IST = ZoneId.of("Europe/Istanbul");

    // Shaped like Google Calendar's export.
    private static final String ICS = """
            BEGIN:VCALENDAR
            PRODID:-//Google Inc//Google Calendar 70.9054//EN
            VERSION:2.0
            CALSCALE:GREGORIAN
            X-WR-TIMEZONE:Europe/Istanbul
            BEGIN:VTIMEZONE
            TZID:Europe/Istanbul
            X-LIC-LOCATION:Europe/Istanbul
            BEGIN:STANDARD
            TZOFFSETFROM:+0300
            TZOFFSETTO:+0300
            TZNAME:GMT+3
            DTSTART:19700101T000000
            END:STANDARD
            END:VTIMEZONE
            BEGIN:VEVENT
            DTSTART;TZID=Europe/Istanbul:20261201T100000
            DTEND;TZID=Europe/Istanbul:20261201T110000
            RRULE:FREQ=WEEKLY;BYDAY=TU,SA
            EXDATE;TZID=Europe/Istanbul:20261226T100000
            UID:weekly@test
            SUMMARY:Weekly standup
            END:VEVENT
            BEGIN:VEVENT
            DTSTART;TZID=Europe/Istanbul:20261222T150000
            DTEND;TZID=Europe/Istanbul:20261222T160000
            RECURRENCE-ID;TZID=Europe/Istanbul:20261222T100000
            UID:weekly@test
            SUMMARY:Weekly standup (moved)
            END:VEVENT
            BEGIN:VEVENT
            DTSTART;VALUE=DATE:20261218
            DTEND;VALUE=DATE:20261221
            UID:trip@test
            SUMMARY:Bolu trip
            LOCATION:Abant
            END:VEVENT
            BEGIN:VEVENT
            DTSTART:20261219T060000Z
            DTEND:20261219T070000Z
            UID:single@test
            SUMMARY:Danışman görüşmesi
            END:VEVENT
            BEGIN:VEVENT
            DTSTART:20261219T120000Z
            DTEND:20261219T130000Z
            STATUS:CANCELLED
            UID:cancelled@test
            SUMMARY:Cancelled thing
            END:VEVENT
            BEGIN:VEVENT
            DTSTART:20261220T090000Z
            DTEND:20261220T100000Z
            UID:tomorrow@test
            SUMMARY:Tomorrow
            END:VEVENT
            END:VCALENDAR
            """.replace("\n", "\r\n");

    @BeforeAll
    static void pinZone() {
        TimeZone.setDefault(TimeZone.getTimeZone(IST));
    }

    private static List<CalendarEvent> on(LocalDate date) {
        ICalendar cal = Biweekly.parse(ICS).first();
        return CalendarClient.eventsOn(cal, date, IST, "Test");
    }

    @Test
    void saturdayHasRecurringAllDayAndSingleEvents() {
        List<CalendarEvent> events = on(LocalDate.of(2026, 12, 19));

        assertThat(events).extracting(CalendarEvent::title)
                .containsExactlyInAnyOrder("Weekly standup", "Bolu trip", "Danışman görüşmesi");

        CalendarEvent standup = events.stream().filter(e -> e.title().equals("Weekly standup")).findFirst().orElseThrow();
        assertThat(standup.start()).isEqualTo(LocalDateTime.of(2026, 12, 19, 10, 0));
        assertThat(standup.end()).isEqualTo(LocalDateTime.of(2026, 12, 19, 11, 0));

        CalendarEvent single = events.stream().filter(e -> e.title().equals("Danışman görüşmesi")).findFirst().orElseThrow();
        assertThat(single.start()).isEqualTo(LocalDateTime.of(2026, 12, 19, 9, 0)); // 06:00Z = 09:00 Istanbul

        CalendarEvent trip = events.stream().filter(CalendarEvent::allDay).findFirst().orElseThrow();
        assertThat(trip.title()).isEqualTo("Bolu trip");
        assertThat(trip.location()).isEqualTo("Abant");
    }

    @Test
    void multiDayAllDayEventEndsOnItsExclusiveEndDate() {
        assertThat(on(LocalDate.of(2026, 12, 20))).extracting(CalendarEvent::title).contains("Bolu trip");
        assertThat(on(LocalDate.of(2026, 12, 21))).extracting(CalendarEvent::title).doesNotContain("Bolu trip");
    }

    @Test
    void editedOccurrenceReplacesTheOriginal() {
        List<CalendarEvent> events = on(LocalDate.of(2026, 12, 22));
        assertThat(events).extracting(CalendarEvent::title).containsExactly("Weekly standup (moved)");
        assertThat(events.getFirst().start()).isEqualTo(LocalDateTime.of(2026, 12, 22, 15, 0));
    }

    @Test
    void excludedDateIsSkipped() {
        assertThat(on(LocalDate.of(2026, 12, 26))).isEmpty();
    }
}
