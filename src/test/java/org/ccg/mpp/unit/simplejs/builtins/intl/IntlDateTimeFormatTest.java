package org.ccg.mpp.unit.simplejs.builtins.intl;

import static org.ccg.mpp.unit.simplejs.builtins.intl.IntlScripts.assertEval;
import static org.ccg.mpp.unit.simplejs.builtins.intl.IntlScripts.error;
import static org.ccg.mpp.unit.simplejs.builtins.intl.IntlScripts.eval;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.junit.jupiter.api.Test;

public class IntlDateTimeFormatTest {
    private static final String WHEN = "Date.UTC(2026, 11, 6, 15, 4, 5, 21)";

    private static String format(String locale, String options) {
        return eval("new Intl.DateTimeFormat('" + locale + "', " + options + ").format(" + WHEN + ")");
    }

    @Test
    public void test_default_components_and_styles() {
        assertEquals("12/6/2026", format("en-US", "{ timeZone: 'UTC' }"));
        assertEquals("06/12/2026", format("en-GB", "{ timeZone: 'UTC' }"));
        assertEquals("Sonntag, 6. Dezember 2026, 16:04:05 MEZ",
                format("de-DE", "{ timeZone: 'Europe/Berlin', dateStyle: 'full', timeStyle: 'long' }"));
        assertEquals("Dec 6, 2026, 10:04 AM",
                format("en-US", "{ timeZone: 'America/New_York', dateStyle: 'medium', timeStyle: 'short' }"));
        assertEquals("2026年12月6日", format("ja-JP", "{ timeZone: 'UTC', dateStyle: 'long' }"));
        assertEquals("٦‏/١٢‏/٢٠٢٦", format("ar-EG", "{ timeZone: 'UTC' }"));
    }

    @Test
    public void test_requested_components_widen_the_locale_pattern() {
        assertEquals("Sunday, December 6, 2026", format("en-US",
                "{ timeZone: 'UTC', weekday: 'long', year: 'numeric', month: 'long', day: 'numeric' }"));
        assertEquals("diciembre de 2026", format("es", "{ timeZone: 'UTC', month: 'long', year: 'numeric' }"));
        assertEquals("D", format("en", "{ timeZone: 'UTC', month: 'narrow' }"));
        assertEquals("12/06/26",
                format("en-US", "{ timeZone: 'UTC', year: '2-digit', month: '2-digit', day: '2-digit' }"));
        assertEquals("2026 AD", format("en", "{ timeZone: 'UTC', era: 'short', year: 'numeric' }"));
        assertEquals("501 BC", eval("new Intl.DateTimeFormat('en', { timeZone: 'UTC', era: 'short', year: 'numeric' })"
                + ".format(Date.UTC(-500, 0, 1))"));
    }

    @Test
    public void test_hour_cycles_day_periods_and_fractions() {
        assertEquals("3:04 PM", format("en-US", "{ timeZone: 'UTC', hour: 'numeric', minute: '2-digit' }"));
        assertEquals("15:04",
                format("en-US", "{ timeZone: 'UTC', hour: 'numeric', minute: '2-digit', hour12: false }"));
        assertEquals("3:04 PM", format("de", "{ timeZone: 'UTC', hour: 'numeric', minute: '2-digit', hour12: true }"));
        assertEquals("03:04:05.021 PM", format("en-US",
                "{ timeZone: 'UTC', hour: '2-digit', minute: '2-digit', second: '2-digit', fractionalSecondDigits: 3 }"));
        assertEquals("3 in the afternoon", format("en", "{ timeZone: 'UTC', hour: 'numeric', dayPeriod: 'short' }"));
        assertEquals("in the morning",
                eval("new Intl.DateTimeFormat('en', { timeZone: 'UTC', dayPeriod: 'long' })" + ".format(0)"));
        assertEquals("h11|h23|h12|h24",
                eval("""
                        [new Intl.DateTimeFormat('ja', { hour: 'numeric', hour12: true }).resolvedOptions().hourCycle,
                         new Intl.DateTimeFormat('en', { hour: 'numeric', hour12: false }).resolvedOptions().hourCycle,
                         new Intl.DateTimeFormat('en', { hour: 'numeric' }).resolvedOptions().hourCycle,
                         new Intl.DateTimeFormat('en-u-hc-h24', { hour: 'numeric' }).resolvedOptions().hourCycle].join('|')"""));
        assertEquals("15:04",
                format("en-US", "{ timeZone: 'UTC', hour: 'numeric', minute: '2-digit', hourCycle: 'h23' }"));
        assertEquals("14:12:47 Coordinated Universal Time", eval("""
                new Intl.DateTimeFormat('en-US', { timeStyle: 'full', timeZone: 'UTC', hourCycle: 'h23' })
                    .format(new Date('1886-05-01T14:12:47Z'))"""));
        assertEquals("00:00", eval("new Intl.DateTimeFormat('ko', { hour: 'numeric', minute: 'numeric', hour12: false,"
                + " timeZone: 'UTC' }).format(0)"));
    }

    @Test
    public void test_time_zones_names_and_offsets() {
        assertEquals("2 PM JST".replace(' ', ' ').replaceFirst(" JST", " JST"),
                eval("new Intl.DateTimeFormat('en-US', { timeZone: 'Asia/Tokyo', timeZoneName: 'short', hour: "
                        + "'numeric' }).format(Date.UTC(2026, 11, 6, 5))"));
        assertTrue(eval("new Intl.DateTimeFormat('en-US', { timeZone: 'Asia/Kolkata', timeZoneName: 'shortOffset', "
                + "hour: 'numeric', minute: 'numeric' }).format(Date.UTC(2026, 11, 6, 5))").endsWith("GMT+5:30"));
        assertTrue(eval("new Intl.DateTimeFormat('en-US', { timeZone: 'America/Los_Angeles', timeZoneName: 'long' })"
                + ".format(Date.UTC(2026, 6, 6, 5))").endsWith("Pacific Daylight Time"));
        assertEquals("11 PM GMT+23|GMT+23:00|GMT", eval("""
                [new Intl.DateTimeFormat('en', { timeZone: '+23', timeZoneName: 'short', hour: 'numeric' }).format(0),
                 new Intl.DateTimeFormat('en', { timeZone: '+23', timeZoneName: 'long' }).formatToParts(0)
                    .find(p => p.type === 'timeZoneName').value,
                 new Intl.DateTimeFormat('en', { timeZone: '+00:00', timeZoneName: 'short' }).formatToParts(0)
                    .find(p => p.type === 'timeZoneName').value].join('|')"""));
        assertEquals("+00:00|Etc/GMT|EST|UTC|America/New_York|+05:30|-02:32", eval("""
                ['-00', 'etc/gmt', 'est', 'utc', 'AMERICA/NEW_YORK', '+0530', '-02:32']
                    .map(timeZone => new Intl.DateTimeFormat('en', { timeZone }).resolvedOptions().timeZone)
                    .join('|')"""));
        error(RangeErrorException.class, "new Intl.DateTimeFormat('en', { timeZone: 'Mars/Olympus' })");
        error(RangeErrorException.class, "new Intl.DateTimeFormat('en', { timeZone: 'asıa/baku' })");
        error(RangeErrorException.class, "new Intl.DateTimeFormat('en', { timeZone: '+24:00' })");
    }

    @Test
    public void test_format_to_parts_and_ranges() {
        assertEquals(
                "month:Dec,literal: ,day:6,literal:, ,year:2026,literal:, ,hour:3,literal::,minute:04,"
                        + "literal: ,dayPeriod:PM",
                eval("""
                        new Intl.DateTimeFormat('en-US', { timeZone: 'UTC', dateStyle: 'medium', timeStyle: 'short' })
                            .formatToParts(Date.UTC(2026, 11, 6, 15, 4)).map(p => p.type + ':' + p.value).join()"""));
        assertEquals("Jan 3 – 5, 2019|Jan 3 – Mar 4, 2019|Jan 3, 2019 – Mar 4, 2020|1/3/2019 – 1/5/2019|1/3/2019",
                eval("""
                        const d = new Intl.DateTimeFormat('en-US', { year: 'numeric', month: 'short', day: 'numeric',
                            timeZone: 'UTC' });
                        const n = new Intl.DateTimeFormat('en-US', { timeZone: 'UTC' });
                        [d.formatRange(Date.UTC(2019, 0, 3), Date.UTC(2019, 0, 5)),
                         d.formatRange(Date.UTC(2019, 0, 3), Date.UTC(2019, 2, 4)),
                         d.formatRange(Date.UTC(2019, 0, 3), Date.UTC(2020, 2, 4)),
                         n.formatRange(Date.UTC(2019, 0, 3), Date.UTC(2019, 0, 5)),
                         n.formatRange(Date.UTC(2019, 0, 3), Date.UTC(2019, 0, 3))].join('|')"""));
        assertEquals("Aug 4, 2021, 12:30 AM – 11:30 PM", eval("""
                new Intl.DateTimeFormat('en-US', { dateStyle: 'medium', timeStyle: 'short', timeZone: 'UTC' })
                    .formatRange(Date.UTC(2021, 7, 4, 0, 30), Date.UTC(2021, 7, 4, 23, 30))"""));
        assertEquals("shared,shared,startRange", eval("""
                const parts = new Intl.DateTimeFormat('en-US', { year: 'numeric', month: 'short', day: 'numeric',
                    timeZone: 'UTC' }).formatRangeToParts(Date.UTC(2019, 0, 3), Date.UTC(2019, 0, 5));
                parts.slice(0, 3).map(p => p.source).join()"""));
        error(TypeErrorException.class, "new Intl.DateTimeFormat('en').formatRange(new Date(0))");
        error(TypeErrorException.class,
                "new Intl.DateTimeFormat('en').formatRange(0, Temporal.Instant.from(" + "'2021-08-04T00:30:45Z'))");
        error(RangeErrorException.class, "new Intl.DateTimeFormat('en').format(8.65e15)");
    }

    @Test
    public void test_temporal_values_use_their_own_fields() {
        assertEval("12/6/2026|3:04:05 PM|6.12.2026, 15:04:00|12/2026|12/6|December|A", """
                [Temporal.PlainDate.from('2026-12-06').toLocaleString('en-US'),
                 Temporal.PlainTime.from('15:04:05').toLocaleString('en-US'),
                 Temporal.PlainDateTime.from('2026-12-06T15:04').toLocaleString('de-DE'),
                 Temporal.PlainYearMonth.from('2026-12').toLocaleString('en-US'),
                 Temporal.PlainMonthDay.from('12-06').toLocaleString('en-US'),
                 new Intl.DateTimeFormat('en-US', { month: 'long' }).format(Temporal.PlainDate.from('2026-12-06')),
                 new Intl.DateTimeFormat('en', { era: 'narrow' }).formatToParts(Temporal.PlainDate.from('2025-11-04'))
                    .find(p => p.type === 'era').value].join('|')""");
        assertEval("12/6/2026, 3:04:00 PM|12/6/2026, 2:04:00 PM", """
                [Temporal.ZonedDateTime.from('2026-12-06T15:04[Europe/Paris]').toLocaleString('en-US'),
                 Temporal.Instant.from('2026-12-06T14:04:00Z').toLocaleString('en-US', { timeZone: 'UTC' })]
                    .join('|')""");
        error(TypeErrorException.class, "new Intl.DateTimeFormat('en-US', { hour: 'numeric' })"
                + ".format(Temporal.PlainDate.from('2026-12-06'))");
        error(TypeErrorException.class, "new Intl.DateTimeFormat('en-US', { timeStyle: 'short' })"
                + ".format(Temporal.PlainDate.from('2026-12-06'))");
        error(TypeErrorException.class,
                "new Intl.DateTimeFormat('en-US')" + ".format(Temporal.ZonedDateTime.from('2026-12-06T15:04[UTC]'))");
    }

    @Test
    public void test_date_to_locale_string_variants() {
        assertEval("12/6/2026, 3:04:05 PM|06/12/2026|3:04:05 PM|Invalid Date", """
                const d = new Date(Date.UTC(2026, 11, 6, 15, 4, 5));
                [d.toLocaleString('en-US', { timeZone: 'UTC' }), d.toLocaleDateString('fr-FR', { timeZone: 'UTC' }),
                 d.toLocaleTimeString('en-US', { timeZone: 'UTC' }), new Date(NaN).toLocaleString()].join('|')""");
        error(TypeErrorException.class, "new Date(0).toLocaleDateString('en', { timeStyle: 'short' })");
        error(TypeErrorException.class, "new Date(0).toLocaleTimeString('en', { dateStyle: 'short' })");
    }

    @Test
    public void test_resolved_options_and_option_validation() {
        assertEval("""
                {"locale":"en-US","calendar":"gregory","numberingSystem":"latn","timeZone":"UTC","hourCycle":"h12",\
                "hour12":true,"hour":"numeric","fractionalSecondDigits":2}""", """
                JSON.stringify(new Intl.DateTimeFormat('en-US', { timeZone: 'utc', hour: 'numeric',
                    fractionalSecondDigits: 2 }).resolvedOptions())""");
        assertEval("iso8601|gregory|en|full|short", """
                [new Intl.DateTimeFormat('en-u-ca-iso8601').resolvedOptions().calendar,
                 new Intl.DateTimeFormat('en', { calendar: 'GREGORY' }).resolvedOptions().calendar,
                 new Intl.DateTimeFormat('en-u-hc-h11', { hour: 'numeric', hour12: true }).resolvedOptions().locale,
                 new Intl.DateTimeFormat('en', { dateStyle: 'full', timeStyle: 'short' }).resolvedOptions().dateStyle,
                 new Intl.DateTimeFormat('en', { dateStyle: 'full', timeStyle: 'short' }).resolvedOptions().timeStyle]
                    .join('|')""");
        error(TypeErrorException.class, "new Intl.DateTimeFormat('en', { dateStyle: 'full', hour: 'numeric' })");
        error(RangeErrorException.class, "new Intl.DateTimeFormat('en', { calendar: 'x' })");
        error(RangeErrorException.class, "new Intl.DateTimeFormat('en', { calendar: 'gregorian' })");
        error(RangeErrorException.class, "new Intl.DateTimeFormat('en', { month: 'tiny' })");
        error(RangeErrorException.class, "new Intl.DateTimeFormat('en', { fractionalSecondDigits: 4 })");
    }

    @Test
    public void test_numbering_systems_apply_to_every_numeric_field() {
        assertEval("٠٢:٣٥:٠٦٫٧٨٩",
                """
                        new Intl.DateTimeFormat('en-US-u-nu-arab', { hour: 'numeric', minute: 'numeric', second: 'numeric',
                            fractionalSecondDigits: 3, hour12: false, timeZone: 'UTC' }).format(Date.UTC(2024, 0, 1, 2, 35, 6, 789))""");
    }
}
