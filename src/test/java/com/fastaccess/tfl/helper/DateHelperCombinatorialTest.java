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
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.TimeZone;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Combinatorial tests for DateHelper.getDaysBetweenTwoDate, getHoursBetweenTwoDate and
 * getMinutesBetweenTwoDates(old, newDate, format), plus the other DateHelper methods.
 *
 * Input model:
 *   A (unit):   A1 days, A2 hours, A3 minutes (which of the three methods is called)
 *   B (order):  B1 old before newDate (result < 0: the code computes old - newDate),
 *               B2 same instant (0), B3 old after newDate (result > 0)
 *   C (format): C1 date only (dd/MM/yyyy), C2 date and time (dd/MM/yyyy, hh:mma),
 *               C3 input that does not match the format (error)
 *   D (edges):  partial units truncated toward zero, 12 AM / 12 PM, year and month
 *               boundaries, leap day, 2-digit year with month names, lenient parsing
 *
 * C3 always returns null: DateHelper catches the ParseException and prints its stack trace
 * on System.err. System.err is captured around each call, so an error case must print the
 * ParseException and a valid case must print nothing (kills the removed printStackTrace mutants).
 *
 * DateHelper uses Locale.getDefault() and the default time zone, so the tests run with
 * Locale.US and UTC (fixed "AM"/"PM" and "Jan", no daylight saving time), restored after.
 */
public class DateHelperCombinatorialTest
{
    //15/01/2020 10:30 AM UTC, and the same day at midnight
    private static final long JAN_15_2020_1030 = 1579084200000L;
    private static final long JAN_15_2020_0000 = 1579046400000L;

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

    //Pairwise, 9 cases: every pair of blocks in (A,B), (A,C) and (B,C) shows up at least once
    @Tag("pairwise")
    @ParameterizedTest(name = "[Pairwise #{index}] {0}: old={1}, new={2}, format={3}")
    @MethodSource("pairwiseCases")
    void pairwise(String unit, String old, String newDate, DateFormats format, Long expected)
    {
        checkBetween(unit, old, newDate, format, expected);
    }

    static Stream<Arguments> pairwiseCases()
    {
        return Stream.of(
            Arguments.of("days", "10/01/2020", "15/01/2020", DateFormats.S_DDMMYYYY, -5L),                                 //A1 B1 C1
            Arguments.of("days", "15/01/2020, 10:30AM", "15/01/2020, 10:30AM", DateFormats.S_DDMMYYYYHHMMA, 0L),         //A1 B2 C2
            Arguments.of("days", "20/01/2020", "not a date", DateFormats.S_DDMMYYYY, null),                              //A1 B3 C3
            Arguments.of("hours", "13/01/2020, 08:00AM", "15/01/2020, 10:30AM", DateFormats.S_DDMMYYYYHHMMA, -50L),      //A2 B1 C2
            Arguments.of("hours", "15-01-2020", "15-01-2020", DateFormats.S_DDMMYYYY, null),                             //A2 B2 C3
            Arguments.of("hours", "20/01/2020", "15/01/2020", DateFormats.S_DDMMYYYY, 120L),                             //A2 B3 C1
            Arguments.of("minutes", "10/01/2020", "15/01/2020", DateFormats.S_DDMMYYYYHHMMA, null),                      //A3 B1 C3
            Arguments.of("minutes", "15/01/2020", "15/01/2020", DateFormats.S_DDMMYYYY, 0L),                             //A3 B2 C1
            Arguments.of("minutes", "16/01/2020, 01:15PM", "15/01/2020, 10:30AM", DateFormats.S_DDMMYYYYHHMMA, 1605L)    //A3 B3 C2
        );
    }

    //3-wise, 27 cases: every combination of A, B and C (3 x 3 x 3)
    @Tag("3-wise")
    @ParameterizedTest(name = "[3-Wise #{index}] {0}: old={1}, new={2}, format={3}")
    @MethodSource("allCombinationCases")
    void allCombinations(String unit, String old, String newDate, DateFormats format, Long expected)
    {
        checkBetween(unit, old, newDate, format, expected);
    }

    static Stream<Arguments> allCombinationCases()
    {
        return Stream.of(
            //A1, days
            Arguments.of("days", "10/01/2020", "15/01/2020", DateFormats.S_DDMMYYYY, -5L),
            Arguments.of("days", "13/01/2020, 08:00AM", "15/01/2020, 10:30AM", DateFormats.S_DDMMYYYYHHMMA, -2L),
            Arguments.of("days", "10/01/2020", "15/01/2020", DateFormats.S_DDMMYYYYHHMMA, null),
            Arguments.of("days", "15/01/2020", "15/01/2020", DateFormats.S_DDMMYYYY, 0L),
            Arguments.of("days", "15/01/2020, 10:30AM", "15/01/2020, 10:30AM", DateFormats.S_DDMMYYYYHHMMA, 0L),
            Arguments.of("days", "15-01-2020", "15-01-2020", DateFormats.S_DDMMYYYY, null),
            Arguments.of("days", "20/01/2020", "15/01/2020", DateFormats.S_DDMMYYYY, 5L),
            Arguments.of("days", "16/01/2020, 01:15PM", "15/01/2020, 10:30AM", DateFormats.S_DDMMYYYYHHMMA, 1L),
            Arguments.of("days", "20/01/2020", "not a date", DateFormats.S_DDMMYYYY, null),

            //A2, hours
            Arguments.of("hours", "10/01/2020", "15/01/2020", DateFormats.S_DDMMYYYY, -120L),
            Arguments.of("hours", "13/01/2020, 08:00AM", "15/01/2020, 10:30AM", DateFormats.S_DDMMYYYYHHMMA, -50L),
            Arguments.of("hours", "10/01/2020", "15/01/2020", DateFormats.S_DDMMYYYYHHMMA, null),
            Arguments.of("hours", "15/01/2020", "15/01/2020", DateFormats.S_DDMMYYYY, 0L),
            Arguments.of("hours", "15/01/2020, 10:30AM", "15/01/2020, 10:30AM", DateFormats.S_DDMMYYYYHHMMA, 0L),
            Arguments.of("hours", "15-01-2020", "15-01-2020", DateFormats.S_DDMMYYYY, null),
            Arguments.of("hours", "20/01/2020", "15/01/2020", DateFormats.S_DDMMYYYY, 120L),
            Arguments.of("hours", "16/01/2020, 01:15PM", "15/01/2020, 10:30AM", DateFormats.S_DDMMYYYYHHMMA, 26L),
            Arguments.of("hours", "20/01/2020", "not a date", DateFormats.S_DDMMYYYY, null),

            //A3, minutes
            Arguments.of("minutes", "10/01/2020", "15/01/2020", DateFormats.S_DDMMYYYY, -7200L),
            Arguments.of("minutes", "13/01/2020, 08:00AM", "15/01/2020, 10:30AM", DateFormats.S_DDMMYYYYHHMMA, -3030L),
            Arguments.of("minutes", "10/01/2020", "15/01/2020", DateFormats.S_DDMMYYYYHHMMA, null),
            Arguments.of("minutes", "15/01/2020", "15/01/2020", DateFormats.S_DDMMYYYY, 0L),
            Arguments.of("minutes", "15/01/2020, 10:30AM", "15/01/2020, 10:30AM", DateFormats.S_DDMMYYYYHHMMA, 0L),
            Arguments.of("minutes", "15-01-2020", "15-01-2020", DateFormats.S_DDMMYYYY, null),
            Arguments.of("minutes", "20/01/2020", "15/01/2020", DateFormats.S_DDMMYYYY, 7200L),
            Arguments.of("minutes", "16/01/2020, 01:15PM", "15/01/2020, 10:30AM", DateFormats.S_DDMMYYYYHHMMA, 1605L),
            Arguments.of("minutes", "20/01/2020", "not a date", DateFormats.S_DDMMYYYY, null)
        );
    }

    //Higher order: A, B, C plus D (truncation, 12 AM / 12 PM, boundaries, leap day, lenient parsing)
    @Tag("4-wise")
    @ParameterizedTest(name = "[4-Wise #{index}] {0}: old={1}, new={2}, format={3}")
    @MethodSource("higherOrderCases")
    void higherOrder(String unit, String old, String newDate, DateFormats format, Long expected)
    {
        checkBetween(unit, old, newDate, format, expected);
    }

    static Stream<Arguments> higherOrderCases()
    {
        return Stream.of(
            //1 day 23 h 59 min is truncated to 1 day, 12:00AM is midnight
            Arguments.of("days", "16/01/2020, 11:59PM", "15/01/2020, 12:00AM", DateFormats.S_DDMMYYYYHHMMA, 1L),
            //-90 min is truncated toward zero: -1 h, not -2 h
            Arguments.of("hours", "15/01/2020, 10:00AM", "15/01/2020, 11:30AM", DateFormats.S_DDMMYYYYHHMMA, -1L),
            //12:00PM is noon, 12:00AM is midnight
            Arguments.of("hours", "15/01/2020, 12:00PM", "15/01/2020, 12:00AM", DateFormats.S_DDMMYYYYHHMMA, 12L),
            //seconds are truncated: 1 min 59 s -> 1 min
            Arguments.of("minutes", "15/01/2020, 10:31:59AM", "15/01/2020, 10:30:00AM", DateFormats.S_DDMMYYYYHHMMSSA, 1L),
            //year boundary
            Arguments.of("days", "01/01/2021", "31/12/2020", DateFormats.S_DDMMYYYY, 1L),
            //leap day: 29/02/2024 exists
            Arguments.of("days", "01/03/2024", "28/02/2024", DateFormats.S_DDMMYYYY, 2L),
            //whole leap year in minutes: 366 days
            Arguments.of("minutes", "01/01/2021", "01/01/2020", DateFormats.S_DDMMYYYY, 527040L),
            //2-digit year and month names (Locale.US), February 2020 has 29 days
            Arguments.of("days", "01-Mar-20", "01-Feb-20", DateFormats.D_DDMMyy_N, 29L),
            //lenient parsing: 31/02/2023 is 03/03/2023, 15/13/2020 is 15/01/2021
            Arguments.of("days", "31/02/2023", "01/03/2023", DateFormats.S_DDMMYYYY, 2L),
            Arguments.of("hours", "15/13/2020", "15/01/2021", DateFormats.S_DDMMYYYY, 0L),
            //text after the pattern is ignored: the time is dropped by the date-only format
            Arguments.of("days", "15/01/2020, 10:30AM", "14/01/2020", DateFormats.S_DDMMYYYY, 1L),
            //only newDate does not match the format
            Arguments.of("minutes", "15/01/2020", "15-01-2020", DateFormats.S_DDMMYYYY, null)
        );
    }

    //the other DateHelper methods, fixed timestamp 15/01/2020 10:30 AM UTC
    @Tag("other-methods")
    @Test
    void parseAndFormatFixedDate()
    {
        checkOther("parse and format a fixed date", () ->
        {
            assertEquals(JAN_15_2020_0000, DateHelper.parseDate("15/01/2020", DateFormats.S_DDMMYYYY));
            assertEquals(JAN_15_2020_1030, DateHelper.parseDate("15/01/2020, 10:30AM", DateFormats.S_DDMMYYYYHHMMA));
            assertPrintsParseException(() -> assertEquals(0L, DateHelper.parseDate("not a date", DateFormats.S_DDMMYYYY)));   //ParseException -> 0
            assertEquals(JAN_15_2020_0000, DateHelper.getDateOnly("15/01/2020"));
            assertPrintsParseException(() -> assertEquals(0L, DateHelper.getDateOnly("15-01-2020")));                         //ParseException -> 0
            assertEquals("15/01/2020", DateHelper.getDateOnly(JAN_15_2020_1030));
            assertEquals("15/01/2020, 10:30 AM", DateHelper.getDateAndTime(JAN_15_2020_1030));
            assertEquals("10:30 AM", DateHelper.getTimeOnly(JAN_15_2020_1030));
            assertEquals("2020-01-15", DateHelper.getDesiredFormat(DateFormats.D_YYYYMMDD, JAN_15_2020_1030));
            assertEquals("15-Jan-20", DateHelper.getDesiredFormat(DateFormats.D_DDMMyy_N, JAN_15_2020_1030));
            assertEquals("20-Jan-15, 10:30AM", DateHelper.getDesiredFormat(DateFormats.D_YYMMDDHHMMA_N, JAN_15_2020_1030));
            assertEquals("15/01/2020, 10:30:00AM", DateHelper.getDesiredFormat(DateFormats.S_DDMMYYYYHHMMSSA, JAN_15_2020_1030));
            assertEquals("10:30", DateHelper.getDesiredFormat(DateFormats.HHMM, JAN_15_2020_1030));
        });
    }

    //prettifyDate: "hh:mm a" for today, "dd MMM hh:mm a" for any other day
    @Tag("other-methods")
    @Test
    void prettifyDate()
    {
        checkOther("prettifyDate", () ->
        {
            assertEquals("15 Jan 10:30 AM", DateHelper.prettifyDate(JAN_15_2020_1030));
            assertEquals("15 Jan 10:30 AM", DateHelper.prettifyDate(String.valueOf(JAN_15_2020_1030)));
            long now = System.currentTimeMillis();
            assertTrue(DateHelper.prettifyDate(now).matches("\\d{2}:\\d{2} (AM|PM)"));
            assertTrue(DateHelper.prettifyDate(String.valueOf(now)).matches("\\d{2}:\\d{2} (AM|PM)"));
        });
    }

    //methods based on the current date, compared with java.time in UTC
    @Tag("other-methods")
    @Test
    void currentDate()
    {
        checkOther("current date", () ->
        {
            LocalDate today = LocalDate.now(ZoneOffset.UTC);
            DateTimeFormatter ddMMyyyy = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.US);
            DateTimeFormatter ddMMMyy = DateTimeFormatter.ofPattern("dd-MMM-yy", Locale.US);
            assertEquals(today.format(ddMMyyyy), DateHelper.getToday());
            assertEquals(today.plusDays(1).format(ddMMyyyy), DateHelper.getTomorrow());
            String withTime = DateHelper.getTodayWithTime();
            assertTrue(withTime.startsWith(today.format(ddMMyyyy) + " "));
            assertTrue(withTime.matches("\\d{2}/\\d{2}/\\d{4} \\d{2}:\\d{2}:\\d{2}"));
            assertEquals(today.toString(), DateHelper.getDesiredFormat(DateFormats.D_YYYYMMDD));
            assertEquals(today.format(ddMMMyy), DateHelper.getDateFromDays(0));
            assertEquals(today.plusDays(1).format(ddMMMyy), DateHelper.getDateFromDays(1));
            assertEquals(today.minusDays(1).format(ddMMMyy), DateHelper.getDateFromDays(-1));
        });
    }

    //parseAnyDate keeps the time of the LAST format that parses the text:
    //"10:30:15" is parsed by HHMM (10:30, ":15" ignored) and then by HHMMSS (10:30:15)
    @Tag("other-methods")
    @Test
    void parseAnyDate()
    {
        checkOther("parseAnyDate", () ->
        {
            assertEquals((10 * 3600 + 30 * 60 + 15) * 1000L, DateHelper.parseAnyDate("10:30:15"));
            assertPrintsParseException(() -> assertEquals(0L, DateHelper.parseAnyDate("not a date")));   //no format matches
        });
    }

    //Known bug: getDateAndTime(String) passes the String to SimpleDateFormat.format(Object),
    //which only accepts a Date or a Number, so it always throws IllegalArgumentException.
    //Fails on purpose. Excluded from PIT (pom.xml excludedGroups) and from run-analysis.ps1 (-SkipTags known-bug).
    @Tag("known-bug")
    @Test
    void getDateAndTimeFromStringShouldFormat()
    {
        assertEquals("15/01/2020, 10:30 AM",
            assertDoesNotThrow(() -> DateHelper.getDateAndTime(String.valueOf(JAN_15_2020_1030))));
    }

    //expected == null means the dates do not match the format: the method returns null
    //and prints the ParseException on System.err; a valid case prints nothing
    private void checkBetween(String unit, String old, String newDate, DateFormats format, Long expected)
    {
		long start = System.nanoTime();
        try
        {
            Long[] actual = new Long[1];
            String err = errOf(() -> actual[0] = between(unit, old, newDate, format));
            String which = unit + " between " + old + " and " + newDate + " (" + format.getDateFormat() + ")";
            assertEquals(expected, actual[0], which);
            if (expected == null)
            {
                assertTrue(err.contains("java.text.ParseException"), which + ": the ParseException should be printed on System.err");
            }
            else
            {
                assertEquals("", err, which + ": nothing should be printed on System.err");
            }
        }
        finally
        {
            long elapsed = System.nanoTime() - start;
            totalNanos += elapsed;
            //each case time, we use err to not pollute the out
            System.err.printf("  (%s, %s, %s) -> %.3f ms%n", unit, old, newDate, elapsed / 1_000_000.0);
        }
    }

    //calls the method of the unit (A)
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

    //runs the call with System.err captured and returns what it printed there
    //(only around the call: the case times above still go to the real System.err)
    private static String errOf(Runnable call)
    {
        PrintStream originalErr = System.err;
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        System.setErr(new PrintStream(err));
        try
        {
            call.run();
        }
        finally
        {
            System.setErr(originalErr);
        }
        return err.toString();
    }

    //error case of the other methods: DateHelper must print the ParseException on System.err
    private static void assertPrintsParseException(Runnable call)
    {
        assertTrue(errOf(call).contains("java.text.ParseException"),
            "the ParseException should be printed on System.err");
    }

    //times one group of checks on the other methods, like checkBetween
    private void checkOther(String name, Runnable checks)
    {
		long start = System.nanoTime();
        try
        {
            checks.run();
        }
        finally
        {
            long elapsed = System.nanoTime() - start;
            totalNanos += elapsed;
            System.err.printf("  (%s) -> %.3f ms%n", name, elapsed / 1_000_000.0);
        }
    }
}
