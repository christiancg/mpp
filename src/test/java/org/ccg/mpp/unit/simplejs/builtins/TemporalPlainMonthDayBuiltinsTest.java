package org.ccg.mpp.unit.simplejs.builtins;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsString;
import org.junit.jupiter.api.Test;

public class TemporalPlainMonthDayBuiltinsTest {
    private static double num(String source) {
        return ((JsNumber) Interpreter.run(source)).getValue();
    }

    private static String str(String source) {
        return ((JsString) Interpreter.run(source)).getValue();
    }

    private static boolean bool(String source) {
        return ((JsBoolean) Interpreter.run(source)).getValue();
    }

    @Test
    public void test_constructor_validation() {
        assertEquals("11,30",
                str("var d = new Temporal.PlainMonthDay(11, 30); d.monthCode.substring(1) + ',' + d.day"));
        assertEquals(29, num("new Temporal.PlainMonthDay(2, 29).day"));
        assertThrows(RangeErrorException.class, () -> Interpreter.run("new Temporal.PlainMonthDay(2, 30)"));
        assertThrows(RangeErrorException.class, () -> Interpreter.run("new Temporal.PlainMonthDay(13, 1)"));
        assertThrows(TypeErrorException.class, () -> Interpreter.run("Temporal.PlainMonthDay(11, 30)"));
    }

    @Test
    public void test_constructor_calendar_and_reference_year() {
        assertEquals("iso8601", str("new Temporal.PlainMonthDay(11, 30, 'iso8601').calendarId"));
        assertThrows(RangeErrorException.class, () -> Interpreter.run("new Temporal.PlainMonthDay(11, 30, 'gregory')"));
        assertEquals(2000, num("new Temporal.PlainMonthDay(2, 29, 'iso8601', 2000).getISOFields().isoYear"));
        assertEquals(1972, num("new Temporal.PlainMonthDay(11, 30).getISOFields().isoYear"));
    }

    @Test
    public void test_constructor_calendar_non_string_is_type_error() {
        assertThrows(TypeErrorException.class, () -> Interpreter.run("new Temporal.PlainMonthDay(11, 30, 5)"));
    }

    @Test
    public void test_from_fields_calendar_field_flexible() {
        assertEquals("iso8601",
                str("Temporal.PlainMonthDay.from({monthCode: 'M11', day: 30, calendar: 'iso8601'}).calendarId"));
        assertEquals("iso8601", str("Temporal.PlainMonthDay.from({monthCode: 'M11', day: 30, "
                + "calendar: '2020-11-30[u-ca=iso8601]'}).calendarId"));
        assertEquals("iso8601", str("Temporal.PlainMonthDay.from({monthCode: 'M11', day: 30, "
                + "calendar: new Temporal.PlainDate(2020, 1, 1)}).calendarId"));
        assertThrows(RangeErrorException.class,
                () -> Interpreter.run("Temporal.PlainMonthDay.from({monthCode: 'M11', day: 30, calendar: 'hebrew'})"));
        assertThrows(TypeErrorException.class,
                () -> Interpreter.run("Temporal.PlainMonthDay.from({monthCode: 'M11', day: 30, calendar: 5})"));
    }

    @Test
    public void test_type_identity() {
        assertEquals("object", str("typeof new Temporal.PlainMonthDay(11, 30)"));
        assertTrue(bool("new Temporal.PlainMonthDay(11, 30) instanceof Temporal.PlainMonthDay"));
        assertEquals("[object Temporal.PlainMonthDay]",
                str("Object.prototype.toString.call(new Temporal.PlainMonthDay(11, 30))"));
    }

    @Test
    public void test_field_accessors() {
        assertEquals("M11,30,iso8601",
                str("var d = new Temporal.PlainMonthDay(11, 30);" + "d.monthCode + ',' + d.day + ',' + d.calendarId"));
        assertEquals("undefined", str("typeof new Temporal.PlainMonthDay(11, 30).month"));
    }

    @Test
    public void test_accessor_brand_check() {
        assertThrows(TypeErrorException.class, () -> Interpreter.run(
                "Object.getOwnPropertyDescriptor(Temporal.PlainMonthDay.prototype, 'monthCode')" + ".get.call({})"));
    }

    @Test
    public void test_method_brand_check() {
        assertThrows(TypeErrorException.class,
                () -> Interpreter.run("Temporal.PlainMonthDay.prototype.toString.call({})"));
    }

    @Test
    public void test_no_arithmetic_or_compare_surface() {
        assertEquals("undefined", str("typeof new Temporal.PlainMonthDay(11, 30).add"));
        assertEquals("undefined", str("typeof new Temporal.PlainMonthDay(11, 30).until"));
        assertEquals("undefined", str("typeof Temporal.PlainMonthDay.compare"));
    }

    @Test
    public void test_with() {
        assertEquals("11,25", str("var d = new Temporal.PlainMonthDay(11, 30);"
                + "var e = d.with({day: 25}); e.monthCode.substring(1) + ',' + e.day"));
        assertEquals("06,15", str("var d = new Temporal.PlainMonthDay(11, 30);"
                + "var e = d.with({monthCode: 'M06', day: 15}); e.monthCode.substring(1) + ',' + e.day"));
    }

    @Test
    public void test_equals() {
        assertTrue(bool("new Temporal.PlainMonthDay(11, 30).equals('11-30')"));
        assertTrue(bool("!new Temporal.PlainMonthDay(11, 30).equals(new Temporal.PlainMonthDay(11, 29))"));
        assertTrue(bool(
                "!new Temporal.PlainMonthDay(2, 29, 'iso8601', 2000)" + ".equals(new Temporal.PlainMonthDay(2, 29))"));
    }

    @Test
    public void test_from() {
        assertEquals("11,30",
                str("var d = Temporal.PlainMonthDay.from('11-30');" + "d.monthCode.substring(1) + ',' + d.day"));
        assertEquals("11,30",
                str("var d = Temporal.PlainMonthDay.from('--11-30');" + "d.monthCode.substring(1) + ',' + d.day"));
        // referenceISOYear is always forced to 1972 when parsed from a string, per
        // CalendarMonthDayFromFields - the parsed year is discarded, not preserved.
        assertEquals(1972, num("Temporal.PlainMonthDay.from('2020-11-30').getISOFields().isoYear"));
        assertEquals("11,30", str(
                "var d = Temporal.PlainMonthDay.from({monthCode: 'M11', day: 30}); d.monthCode.substring(1) + ',' + d.day"));
        assertTrue(bool("var a = new Temporal.PlainMonthDay(11, 30); Temporal.PlainMonthDay.from(a).equals(a)"));
    }

    @Test
    public void test_string_forms_and_iso_fields() {
        assertEquals("11-30", str("new Temporal.PlainMonthDay(11, 30).toString()"));
        assertEquals("1972-11-30[u-ca=iso8601]",
                str("new Temporal.PlainMonthDay(11, 30).toString({calendarName: 'always'})"));
        assertEquals("11-30", str("new Temporal.PlainMonthDay(11, 30).toJSON()"));
        assertEquals("11/30", str("new Temporal.PlainMonthDay(11, 30).toLocaleString('en-US')"));
        assertEquals("iso8601,30,11,1972", str("var f = new Temporal.PlainMonthDay(11, 30).getISOFields();"
                + "f.calendar + ',' + f.isoDay + ',' + f.isoMonth + ',' + f.isoYear"));
    }

    @Test
    public void test_value_of_throws() {
        assertThrows(TypeErrorException.class, () -> Interpreter.run("new Temporal.PlainMonthDay(11, 30).valueOf()"));
        assertThrows(TypeErrorException.class, () -> Interpreter.run("+new Temporal.PlainMonthDay(11, 30)"));
    }

    @Test
    public void test_to_plain_date() {
        assertEquals("2020-11-30", str("new Temporal.PlainMonthDay(11, 30).toPlainDate({year: 2020}).toString()"));
        assertEquals("2019-02-28", str("new Temporal.PlainMonthDay(2, 29).toPlainDate({year: 2019}).toString()"));
        assertThrows(TypeErrorException.class,
                () -> Interpreter.run("new Temporal.PlainMonthDay(11, 30).toPlainDate()"));
    }

    @Test
    public void test_constructor_non_finite_field_rejected() {
        assertThrows(RangeErrorException.class, () -> Interpreter.run("new Temporal.PlainMonthDay(NaN, 1)"));
    }

    @Test
    public void test_from_rejects_non_convertible_and_missing_fields() {
        assertThrows(TypeErrorException.class, () -> Interpreter.run("Temporal.PlainMonthDay.from(42)"));
        assertThrows(TypeErrorException.class, () -> Interpreter.run("Temporal.PlainMonthDay.from({day: 30})"));
        assertThrows(TypeErrorException.class, () -> Interpreter.run("Temporal.PlainMonthDay.from({month: 11})"));
        assertThrows(RangeErrorException.class,
                () -> Interpreter.run("Temporal.PlainMonthDay.from({month: 6, monthCode: 'M11', day: 30})"));
    }

    @Test
    public void test_from_month_field_without_month_code() {
        assertEquals("11,30", str("var d = Temporal.PlainMonthDay.from({month: 11, day: 30});"
                + "d.monthCode.substring(1) + ',' + d.day"));
    }

    @Test
    public void test_invalid_month_codes_rejected() {
        assertThrows(RangeErrorException.class,
                () -> Interpreter.run("Temporal.PlainMonthDay.from({monthCode: 'X11', day: 30})"));
        assertThrows(RangeErrorException.class,
                () -> Interpreter.run("Temporal.PlainMonthDay.from({monthCode: 'M13', day: 30})"));
        assertThrows(RangeErrorException.class,
                () -> Interpreter.run("Temporal.PlainMonthDay.from({monthCode: 'Mxx', day: 30})"));
    }

    @Test
    public void test_options_must_be_object() {
        assertThrows(TypeErrorException.class,
                () -> Interpreter.run("new Temporal.PlainMonthDay(11, 30).with({day: 1}, 42)"));
    }

    @Test
    public void test_with_rejects_non_object() {
        assertThrows(TypeErrorException.class, () -> Interpreter.run("new Temporal.PlainMonthDay(11, 30).with(42)"));
    }

    @Test
    public void test_with_explicit_overflow() {
        assertEquals("06,15",
                str("var d = new Temporal.PlainMonthDay(11, 30);"
                        + "var e = d.with({monthCode: 'M06', day: 15}, {overflow: 'reject'});"
                        + "e.monthCode.substring(1) + ',' + e.day"));
    }

    @Test
    public void test_with_rejects_calendar_and_time_zone_properties() {
        assertThrows(TypeErrorException.class,
                () -> Interpreter.run("new Temporal.PlainMonthDay(11, 30).with({day: 1, calendar: 'iso8601'})"));
        assertThrows(TypeErrorException.class,
                () -> Interpreter.run("new Temporal.PlainMonthDay(11, 30).with({day: 1, timeZone: 'UTC'})"));
    }

    @Test
    public void test_with_rejects_no_recognized_fields() {
        assertThrows(TypeErrorException.class, () -> Interpreter.run("new Temporal.PlainMonthDay(11, 30).with({})"));
    }

    @Test
    public void test_from_plain_date_plain_date_time_and_zoned_date_time_fast_paths() {
        assertEquals(1972,
                num("Temporal.PlainMonthDay.from(new Temporal.PlainDate(2020, 11, 30)).getISOFields().isoYear"));
        assertEquals(1972, num(
                "Temporal.PlainMonthDay.from(new Temporal.PlainDateTime(2020, 11, 30, 10)).getISOFields().isoYear"));
        assertEquals(1972,
                num("Temporal.PlainMonthDay.from("
                        + "Temporal.ZonedDateTime.from('2020-11-30T10:00:00-05:00[America/New_York]'))"
                        + ".getISOFields().isoYear"));
    }

    @Test
    public void test_from_rejects_non_string_month_code() {
        assertThrows(TypeErrorException.class,
                () -> Interpreter.run("Temporal.PlainMonthDay.from({monthCode: 5, day: 1})"));
    }

    @Test
    public void test_from_rejects_non_positive_day() {
        assertThrows(RangeErrorException.class,
                () -> Interpreter.run("Temporal.PlainMonthDay.from({monthCode: 'M11', day: -1})"));
    }

    @Test
    public void test_reflect_construct_uses_new_target_prototype() {
        assertTrue(bool("function Sub() {} Sub.prototype = Object.create(Temporal.PlainMonthDay.prototype); "
                + "var d = Reflect.construct(Temporal.PlainMonthDay, [11, 30], Sub); "
                + "Object.getPrototypeOf(d) === Sub.prototype"));
    }

    @Test
    public void test_a_year_past_the_int_range_still_decides_the_leap_day() {
        assertEquals("02-29", str("Temporal.PlainMonthDay.from({ year: 1000000000000004, month: 2, day: 29 },"
                + " { overflow: 'reject' }).toString()"));
        assertEquals("02-28",
                str("Temporal.PlainMonthDay.from({ year: 1000000000000001, month: 2, day: 29 }).toString()"));
        assertEquals("02-28", str("Temporal.PlainMonthDay.from({ year: 1900, month: 2, day: 29 }).toString()"));
        assertEquals("02-29", str("Temporal.PlainMonthDay.from({ year: -4, month: 2, day: 29 }).toString()"));
        assertEquals("02-28", str("new Temporal.PlainMonthDay(2, 29).with({ year: 1000000000000001 }).toString()"));
        assertEquals("02-29",
                str("new Temporal.PlainMonthDay(2, 28).with({ year: 1000000000000004, day: 29 }).toString()"));
        assertThrows(RangeErrorException.class,
                () -> Interpreter.run("Temporal.PlainMonthDay.from({ year: Infinity, month: 2, day: 1 })"));
    }
}
