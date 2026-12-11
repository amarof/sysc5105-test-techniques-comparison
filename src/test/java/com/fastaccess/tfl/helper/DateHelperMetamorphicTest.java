package com.fastaccess.tfl.helper;

import com.fastaccess.tfl.helper.DateHelper.DateFormats;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.Locale;
import java.util.TimeZone;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Metamorphic tests for DateHelper. No expected value is written by hand: each test runs a
 * SEED input and FOLLOW-UP inputs built from it, and checks a Metamorphic Relation (MR)
 * between their outputs.
 *
 * The OUTCOME of a call = its return value AND whether it printed a ParseException on
 * System.err (DateHelper's only error signal besides null / 0). The relations compare both.
 *
 * MRs from the guidelines:
 *   MR1 antisymmetry   between(d1, d2) -> between(d2, d1): the value is negated, for days,
 *                      hours and minutes; an invalid pair stays null and still prints.
 *   MR2 units          days, hours and minutes of the same pair: days == hours / 24 and
 *                      hours == minutes / 60. The guidelines state it for whole days
 *                      (hours == 24 * days); with Java's integer division (truncated toward
 *                      zero, like TimeUnit.convert) it holds for ANY difference, so partial
 *                      and negative differences are seeds too.
 *   MR3 format         the same date written in different formats gives the same parseDate
 *                      value and the same number of days between two dates.
 *   MR4 round trip     getDesiredFormat(f, parseDate(s, f)) == s, and
 *                      getDateOnly(getDateOnly(s)) == s.
 *   MR5 day offset     getDateFromDays(n) is n days after getDateFromDays(0) (clock-dependent
 *                      output checked without knowing today's date).
 *
 * MRs added to the guidelines, so the suite covers the same methods as the other DateHelper
 * suites (in particular every catch block and the clock-dependent methods):
 *   MR6 same API       methods that do the same thing must agree, including on errors:
 *                      getDateOnly(s) == parseDate(s, dd/MM/yyyy),
 *                      parseAnyDate(s) == parseDate(s, hh:mm:ss) for a time-only text
 *                      (hh:mm:ss is the last format, and no date format matches it),
 *                      parseAnyDate(bad) == parseDate(bad, f) == 0, both printing.
 *   MR7 composition    getDateAndTime(t) == getDateOnly(t) + ", " + getTimeOnly(t),
 *                      prettifyDate(t) == prettifyDate(String.valueOf(t)),
 *                      prettifyDate(t) == getTimeOnly(t) if t is today, else the day and month
 *                      of getDesiredFormat(dd-MMM-yy, t) + " " + getTimeOnly(t).
 *   MR8 clock          methods that read the clock agree with the methods that take a
 *                      timestamp: getToday() == getDateOnly(now), getTomorrow() is 1 day after
 *                      getToday(), getTodayWithTime() starts with getToday(),
 *                      getDesiredFormat(f) == getDesiredFormat(f, now).
 *
 * DateHelper uses Locale.getDefault() and the default time zone, so the tests run with
 * Locale.US and UTC (fixed "AM"/"PM" and "Jan", no daylight saving time), restored after.
 */
public class DateHelperMetamorphicTest
{
    private static final long DAY = 24L * 60 * 60 * 1000;
    //15/01/2020 10:30 AM UTC and 15/01/2020 10:45 PM UTC, only used as seeds
    private static final long JAN_15_2020_1030 = 1579084200000L;
    private static final long JAN_15_2020_2245 = 1579128300000L;

    private static Locale originalLocale;
    private static TimeZone originalTimeZone;
	private static long totalNanos = 0;

    @BeforeAll
    static void fixLocaleAndTimeZone()
    {
        originalLocale = Locale.getDefault();
        originalTimeZone = TimeZone.getDefault();
        Locale.setDefault(Locale.US);
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    }

	@AfterAll
	static void printTotalTime() {
		System.err.printf("Total execution time: %.3f ms%n", totalNanos / 1_000_000.0);
		totalNanos = 0;
        Locale.setDefault(originalLocale);
        TimeZone.setDefault(originalTimeZone);
	}

    //date pairs of the guidelines, plus a partial, a negative partial and an invalid pair
    static Stream<Arguments> datePairSeeds()
    {
        return Stream.of(
            Arguments.of("2024-01-15", "2024-01-10", DateFormats.D_YYYYMMDD),                       //5 whole days
            Arguments.of("2024-03-01", "2024-02-28", DateFormats.D_YYYYMMDD),                       //across 29/02
            Arguments.of("2021-01-02", "2020-12-30", DateFormats.D_YYYYMMDD),                       //across a year end
            Arguments.of("15/01/2024, 08:30AM", "12/01/2024, 08:30AM", DateFormats.S_DDMMYYYYHHMMA),//whole days with a time
            Arguments.of("21/01/2020, 09:00AM", "15/01/2020, 10:30AM", DateFormats.S_DDMMYYYYHHMMA),//5 d 22 h 30 min
            Arguments.of("15/01/2020, 10:00AM", "15/01/2020, 11:30AM", DateFormats.S_DDMMYYYYHHMMA),//-1 h 30 min
            Arguments.of("2024-01-15", "not a date", DateFormats.D_YYYYMMDD)                        //invalid newDate
        );
    }

    //MR1: swapping the dates negates the result of the three methods
    @Tag("mr1-antisymmetry")
    @ParameterizedTest(name = "[MR1 antisymmetry #{index}] {0} / {1}")
    @MethodSource("datePairSeeds")
    void mr1Antisymmetry(String d1, String d2, DateFormats format)
    {
        timed("MR1 " + d1 + " / " + d2, () ->
        {
            for (String unit : new String[] {"days", "hours", "minutes"})
            {
                Outcome<Long> seed = outcome(() -> between(unit, d1, d2, format));
                Outcome<Long> followUp = outcome(() -> between(unit, d2, d1, format));
                String which = unit + " between " + d1 + " and " + d2;
                assertEquals(seed.printed, followUp.printed, which + ": both print a ParseException or neither does");
                assertEquals(seed.value == null ? null : -seed.value, followUp.value, which + ": swapping must negate");
            }
        });
    }

    //MR2: days == hours / 24 and hours == minutes / 60 for the same pair
    @Tag("mr2-units")
    @ParameterizedTest(name = "[MR2 units #{index}] {0} / {1}")
    @MethodSource("datePairSeeds")
    void mr2Units(String d1, String d2, DateFormats format)
    {
        timed("MR2 " + d1 + " / " + d2, () ->
        {
            Outcome<Long> days = outcome(() -> DateHelper.getDaysBetweenTwoDate(d1, d2, format));
            Outcome<Long> hours = outcome(() -> DateHelper.getHoursBetweenTwoDate(d1, d2, format));
            Outcome<Long> minutes = outcome(() -> DateHelper.getMinutesBetweenTwoDates(d1, d2, format));
            assertEquals(days.printed, hours.printed, "days and hours print the same");
            assertEquals(hours.printed, minutes.printed, "hours and minutes print the same");
            if (hours.value == null || minutes.value == null)
            {
                assertNull(days.value, "days is null like the others");
                assertNull(hours.value, "hours is null like the others");
                assertNull(minutes.value, "minutes is null like the others");
                return;
            }
            assertEquals(hours.value / 24, days.value, "days == hours / 24");
            assertEquals(minutes.value / 60, hours.value, "hours == minutes / 60");
        });
    }

    //MR3: the same dates in three formats, same parseDate value and same days between
    @Tag("mr3-format")
    @Test
    void mr3FormatInvariance()
    {
        timed("MR3 format invariance", () ->
        {
            long iso = DateHelper.parseDate("2024-01-15", DateFormats.D_YYYYMMDD);
            assertEquals(iso, DateHelper.parseDate("15/01/2024", DateFormats.S_DDMMYYYY), "dd/MM/yyyy");
            assertEquals(iso, DateHelper.parseDate("15-Jan-24", DateFormats.D_DDMMyy_N), "dd-MMM-yy");

            Long days = DateHelper.getDaysBetweenTwoDate("2024-01-20", "2024-01-15", DateFormats.D_YYYYMMDD);
            assertEquals(days, DateHelper.getDaysBetweenTwoDate("20/01/2024", "15/01/2024", DateFormats.S_DDMMYYYY), "dd/MM/yyyy");
            assertEquals(days, DateHelper.getDaysBetweenTwoDate("20-Jan-24", "15-Jan-24", DateFormats.D_DDMMyy_N), "dd-MMM-yy");
        });
    }

    //MR4: parse then format gives the text back, in several formats
    @Tag("mr4-round-trip")
    @ParameterizedTest(name = "[MR4 round trip #{index}] {0}")
    @MethodSource("roundTripSeeds")
    void mr4RoundTrip(String text, DateFormats format)
    {
        timed("MR4 " + text, () ->
        {
            long parsed = DateHelper.parseDate(text, format);
            assertEquals(text, DateHelper.getDesiredFormat(format, parsed), "format(parse(text)) == text");
            if (format == DateFormats.S_DDMMYYYY)
            {
                assertEquals(text, DateHelper.getDateOnly(DateHelper.getDateOnly(text)), "getDateOnly(getDateOnly(text)) == text");
            }
        });
    }

    static Stream<Arguments> roundTripSeeds()
    {
        return Stream.of(
            Arguments.of("2024-01-15", DateFormats.D_YYYYMMDD),
            Arguments.of("15/01/2024", DateFormats.S_DDMMYYYY),
            Arguments.of("15-Jan-24", DateFormats.D_DDMMyy_N),
            Arguments.of("15/01/2024, 10:30PM", DateFormats.S_DDMMYYYYHHMMA),
            Arguments.of("24-Jan-15, 12:05:09AM", DateFormats.D_YYMMDDHHMMSSA_N)
        );
    }

    //MR5: getDateFromDays(n) is n days after getDateFromDays(0)
    @Tag("mr5-day-offset")
    @ParameterizedTest(name = "[MR5 day offset #{index}] n={0}")
    @MethodSource("offsetSeeds")
    void mr5DayOffset(int n)
    {
        timed("MR5 n=" + n, () ->
        {
            String today = DateHelper.getDateFromDays(0);
            String shifted = DateHelper.getDateFromDays(n);
            assertEquals(Long.valueOf(n), DateHelper.getDaysBetweenTwoDate(shifted, today, DateFormats.D_DDMMyy_N),
                "getDateFromDays(" + n + ") is " + n + " days after getDateFromDays(0)");
        });
    }

    static Stream<Arguments> offsetSeeds()
    {
        return Stream.of(Arguments.of(-5), Arguments.of(-1), Arguments.of(1), Arguments.of(7));
    }

    //MR6: methods that do the same thing agree, on valid and invalid texts
    @Tag("mr6-same-api")
    @ParameterizedTest(name = "[MR6 same API #{index}] {0}")
    @MethodSource("sameApiSeeds")
    void mr6SameApi(String text, boolean timeOnlyOrInvalid)
    {
        timed("MR6 " + text, () ->
        {
            //getDateOnly(String) is parseDate with dd/MM/yyyy
            assertSameOutcome(outcome(() -> DateHelper.parseDate(text, DateFormats.S_DDMMYYYY)),
                outcome(() -> DateHelper.getDateOnly(text)), "getDateOnly(s) == parseDate(s, dd/MM/yyyy)");
            if (!timeOnlyOrInvalid)
            {
                return;
            }
            //parseAnyDate tries every format: the last one, hh:mm:ss, decides for a time-only
            //text, and nothing matches an invalid text (it always prints the failed formats)
            Outcome<Long> any = outcome(() -> DateHelper.parseAnyDate(text));
            Outcome<Long> time = outcome(() -> DateHelper.parseDate(text, DateFormats.HHMMSS));
            assertTrue(any.printed, "parseAnyDate prints the formats that do not match");
            assertEquals(time.value, any.value, "parseAnyDate(s) == parseDate(s, hh:mm:ss)");
        });
    }

    static Stream<Arguments> sameApiSeeds()
    {
        return Stream.of(
            Arguments.of("15/01/2020", false),  //valid date: only getDateOnly == parseDate (several date formats match it)
            Arguments.of("10:30:15", true),     //time only
            Arguments.of("not a date", true)    //invalid for every method
        );
    }

    //MR7: formatting methods agree with each other
    @Tag("mr7-composition")
    @ParameterizedTest(name = "[MR7 composition #{index}] t={0}")
    @MethodSource("timestampSeeds")
    void mr7Composition(long t)
    {
        timed("MR7 t=" + t, () ->
        {
            assertEquals(DateHelper.getDateOnly(t) + ", " + DateHelper.getTimeOnly(t), DateHelper.getDateAndTime(t),
                "getDateAndTime == getDateOnly + \", \" + getTimeOnly");
            String pretty = DateHelper.prettifyDate(t);
            assertEquals(pretty, DateHelper.prettifyDate(String.valueOf(t)), "prettifyDate(long) == prettifyDate(String)");
            boolean today = DateHelper.getDateOnly(t).equals(DateHelper.getDateOnly(System.currentTimeMillis()));
            String dayMonth = DateHelper.getDesiredFormat(DateFormats.D_DDMMyy_N, t).substring(0, 6).replace('-', ' ');
            assertEquals(today ? DateHelper.getTimeOnly(t) : dayMonth + " " + DateHelper.getTimeOnly(t), pretty,
                "prettifyDate shows the day and month only for another day");
        });
    }

    static Stream<Arguments> timestampSeeds()
    {
        long now = System.currentTimeMillis();
        return Stream.of(
            Arguments.of(JAN_15_2020_1030),     //AM, another day
            Arguments.of(JAN_15_2020_2245),     //PM, another day
            Arguments.of(now),                  //today
            Arguments.of(now - 2 * DAY)         //2 days ago
        );
    }

    //MR8: the clock methods agree with the timestamp methods
    @Tag("mr8-clock")
    @Test
    void mr8Clock()
    {
        timed("MR8 clock", () ->
        {
            String today = DateHelper.getToday();
            assertEquals(DateHelper.getDateOnly(System.currentTimeMillis()), today, "getToday() == getDateOnly(now)");
            assertEquals(Long.valueOf(1), DateHelper.getDaysBetweenTwoDate(DateHelper.getTomorrow(), today, DateFormats.S_DDMMYYYY),
                "getTomorrow() is 1 day after getToday()");
            assertTrue(DateHelper.getTodayWithTime().startsWith(today + " "), "getTodayWithTime() starts with getToday()");
            assertEquals(DateHelper.getDesiredFormat(DateFormats.D_YYYYMMDD, System.currentTimeMillis()),
                DateHelper.getDesiredFormat(DateFormats.D_YYYYMMDD), "getDesiredFormat(f) == getDesiredFormat(f, now)");
        });
    }

    //return value and "printed a ParseException on System.err"
    private static final class Outcome<T>
    {
        final T value;
        final boolean printed;

        Outcome(T value, boolean printed)
        {
            this.value = value;
            this.printed = printed;
        }
    }

    private static <T> Outcome<T> outcome(Supplier<T> call)
    {
        PrintStream originalErr = System.err;
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        System.setErr(new PrintStream(err));
        T value;
        try
        {
            value = call.get();
        }
        finally
        {
            System.setErr(originalErr);
        }
        return new Outcome<>(value, err.toString().contains("java.text.ParseException"));
    }

    private static void assertSameOutcome(Outcome<?> expected, Outcome<?> actual, String message)
    {
        assertEquals(expected.value, actual.value, message + ": same value");
        assertEquals(expected.printed, actual.printed, message + ": same ParseException on System.err");
    }

    //calls the method of the unit
    private static Long between(String unit, String old, String newDate, DateFormats format)
    {
        switch (unit)
        {
            case "days":
                return DateHelper.getDaysBetweenTwoDate(old, newDate, format);
            case "hours":
                return DateHelper.getHoursBetweenTwoDate(old, newDate, format);
            case "minutes":
                return DateHelper.getMinutesBetweenTwoDates(old, newDate, format);
            default:
                throw new IllegalArgumentException("unknown unit: " + unit);
        }
    }

    //times one seed with its follow-ups, each case time on System.err like the other suites
    private void timed(String label, Runnable check)
    {
		long start = System.nanoTime();
        try
        {
            check.run();
        }
        finally
        {
            long elapsed = System.nanoTime() - start;
            totalNanos += elapsed;
            System.err.printf("  (%s) -> %.3f ms%n", label, elapsed / 1_000_000.0);
        }
    }
}
