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
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Category-Partition tests for DateHelper, four functional units:
 *   unit 1 = getDaysBetweenTwoDate, getHoursBetweenTwoDate, getMinutesBetweenTwoDates
 *            (old, newDate, format)                            (tag cp-between, 18 frames)
 *   unit 2 = parse one string: parseDate, getDateOnly(String), parseAnyDate (tag cp-parse, 8 frames)
 *   unit 3 = format a timestamp: getDateAndTime(long), getDateOnly(long), getTimeOnly,
 *            getDesiredFormat(format, long), prettifyDate(long), prettifyDate(String)
 *                                                              (tag cp-format, 14 frames,
 *                                                               plus 1 known-bug frame)
 *   unit 4 = current date: getToday, getTomorrow, getTodayWithTime, getDesiredFormat(format),
 *            getDateFromDays                                   (tag cp-current, 7 frames)
 * Frames are built by Base Choice: a base frame, then one block changed at a time.
 * [error] blocks are tested alone, [single] blocks are tested once.
 *
 * Environment: DateHelper uses Locale.getDefault() and the default time zone, so the tests
 * run with Locale.US and UTC (fixed "AM"/"PM" and "Jan", no daylight saving time), restored
 * after. On a ParseException DateHelper prints the stack trace on System.err and returns
 * null or 0: System.err is captured around each call, so an error frame must print the
 * ParseException and a valid frame must print nothing (except parseAnyDate, see unit 2).
 * Expected values are worked out by hand from the calendar (UTC), not computed by DateHelper.
 *
 * ===== Unit 1: the three "between" methods (old, newDate, format) -> old - newDate =====
 *
 * Characteristics and blocks (base choice in *):
 *   A method:          A1 days *, A2 hours, A3 minutes
 *   B order:           B1 old before newDate (result < 0), B2 same (0), B3 old after newDate (> 0) *
 *   C format:          C1 date only dd/MM/yyyy *, C2 date and time dd/MM/yyyy, hh:mma,
 *                      C3 month name and 2-digit year dd-MMM-yy
 *   D old vs format:   D1 matches *, D2 does not match [error]
 *   E new vs format:   E1 matches *, E2 does not match [error]
 *   F difference:      F1 whole units *, F2 partial unit, truncated toward zero
 *   G calendar:        G1 inside one month *, G2 across a year end, G3 across 29/02 [single]
 *   L leniency:        L1 exact text *, L2 out-of-range day rolled over (31/02) [single],
 *                      L3 text after the pattern ignored [single]
 * Constraints:
 *   [error] D2 and E2 return null and print the ParseException. Each method has its OWN
 *           catch block, so the [error] frames are run once per method (6 frames): one
 *           error frame for the days method only would leave 2 of the 3 catch blocks untested.
 *   F2 is infeasible with C1 (two dates without a time are always whole days apart):
 *           C is changed to C2 to make the frame feasible.
 *
 *   #   varied          method   old                    newDate                format     expected
 *   1   base            days     20/01/2020             15/01/2020             dd/MM/yyyy  5
 *   2   A2              hours    20/01/2020             15/01/2020             dd/MM/yyyy  120
 *   3   A3              minutes  20/01/2020             15/01/2020             dd/MM/yyyy  7200
 *   4   B1              days     15/01/2020             20/01/2020             dd/MM/yyyy  -5
 *   5   B2              days     15/01/2020             15/01/2020             dd/MM/yyyy  0
 *   6   C2              days     20/01/2020, 10:30AM    15/01/2020, 10:30AM    + hh:mma    5
 *   7   C3              days     20-Jan-20              15-Jan-20              dd-MMM-yy   5
 *   8   D2 [error]      days     20-01-2020             15/01/2020             dd/MM/yyyy  null
 *   9   D2 [error]      hours    20-01-2020             15/01/2020             dd/MM/yyyy  null
 *   10  D2 [error]      minutes  20-01-2020             15/01/2020             dd/MM/yyyy  null
 *   11  E2 [error]      days     20/01/2020             not a date             dd/MM/yyyy  null
 *   12  E2 [error]      hours    20/01/2020             not a date             dd/MM/yyyy  null
 *   13  E2 [error]      minutes  20/01/2020             not a date             dd/MM/yyyy  null
 *   14  F2 (C1 -> C2)   days     21/01/2020, 09:00AM    15/01/2020, 10:30AM    + hh:mma    5 (5 d 22 h 30 min)
 *   15  G2              days     02/01/2021             30/12/2020             dd/MM/yyyy  3
 *   16  G3 [single]     days     01/03/2024             28/02/2024             dd/MM/yyyy  2
 *   17  L2 [single]     days     31/02/2023             01/03/2023             dd/MM/yyyy  2 (31/02 = 03/03)
 *   18  L3 [single]     days     20/01/2020, 10:30AM    15/01/2020             dd/MM/yyyy  5
 *
 * ===== Unit 2: parse one string -> milliseconds, 0 on error =====
 *
 *   P method:          P1 parseDate(date, format) *, P2 getDateOnly(String) (fixed dd/MM/yyyy),
 *                      P3 parseAnyDate(date) (tries every DateFormats value)
 *   Q text vs format:  Q1 matches *, Q2 matches no format [error]
 *   R content:         R1 date only *, R2 date and time [if P1: only parseDate takes a format]
 *   S formats matched: S1 one *, S2 several, the LAST matching format wins [single, if P3]
 * Constraints:
 *   [error] Q2 once per method (3 catch blocks), like unit 1.
 *   parseAnyDate prints the ParseException of every format that does not match, so it
 *   prints on System.err even when it succeeds.
 *
 *   #   varied          call                                         expected
 *   1   base            parseDate("15/01/2020", dd/MM/yyyy)          15/01/2020 00:00
 *   2   R2              parseDate("15/01/2020, 10:30AM", + hh:mma)   15/01/2020 10:30
 *   3   P2              getDateOnly("15/01/2020")                    15/01/2020 00:00
 *   4   P3              parseAnyDate("15/01/2020")                   15/01/2020 00:00 (dd/MM/yyyy matches last)
 *   5   Q2 [error]      parseDate("not a date", dd/MM/yyyy)          0
 *   6   Q2 [error]      getDateOnly("15-01-2020")                    0
 *   7   Q2 [error]      parseAnyDate("not a date")                   0
 *   8   S2 [single]     parseAnyDate("10:30:15")                     10:30:15 (hh:mm matches 10:30, hh:mm:ss is last)
 *
 * ===== Unit 3: format a timestamp -> String =====
 *
 *   M method:          M1 getDateAndTime(long) *, M2 getDateOnly(long), M3 getTimeOnly,
 *                      M4 getDesiredFormat(format, long), M5 prettifyDate(long),
 *                      M6 prettifyDate(String), M7 getDateAndTime(String) [known bug]
 *   T time of day:     T1 AM *, T2 PM, T3 midnight, printed as 12 AM [single]
 *   N day:             N1 not today *, N2 today [if M5 or M6: prettifyDate prints the
 *                      date only for another day]
 *   U pattern:         U1 numeric yyyy-MM-dd *, U2 month name dd-MMM-yy, U3 month name and
 *                      time yy-MMM-dd, hh:mma, U4 seconds, U5 time only hh:mm [if M4]
 *
 *   #   varied          call (15/01/2020 10:30 AM UTC unless said)      expected
 *   1   base            getDateAndTime                                 15/01/2020, 10:30 AM
 *   2   M2              getDateOnly                                    15/01/2020
 *   3   M3              getTimeOnly                                    10:30 AM
 *   4   M4              getDesiredFormat(yyyy-MM-dd)                   2020-01-15
 *   5   M5              prettifyDate(long)                             15 Jan 10:30 AM
 *   6   M6              prettifyDate(String)                           15 Jan 10:30 AM
 *   7   T2              getDateAndTime, 10:45 PM                       15/01/2020, 10:45 PM
 *   8   T3 [single]     getDateAndTime, midnight                       15/01/2020, 12:00 AM
 *   9   U2              getDesiredFormat(dd-MMM-yy)                    15-Jan-20
 *   10  U3              getDesiredFormat(yy-MMM-dd, hh:mma)            20-Jan-15, 10:30AM
 *   11  U4              getDesiredFormat(dd/MM/yyyy, hh:mm:ssa)        15/01/2020, 10:30:00AM
 *   12  U5              getDesiredFormat(hh:mm)                        10:30
 *   13  N2 (M5)         prettifyDate(now)                              hh:mm AM/PM, no date
 *   14  N2 (M6)         prettifyDate(String of now)                    hh:mm AM/PM, no date
 *   15  M7 [known bug]  getDateAndTime(String)                         always throws (tag known-bug)
 *
 * ===== Unit 4: current date -> String =====
 *
 *   V method:          V1 getToday *, V2 getTomorrow, V3 getTodayWithTime,
 *                      V4 getDesiredFormat(format), V5 getDateFromDays(n)
 *   W days offset:     W1 0 *, W2 positive, W3 negative [if V5]
 * The clock cannot be set, so the expected values are built from LocalDate.now(UTC).
 *
 *   #   varied          call                        expected
 *   1   base            getToday()                  today, dd/MM/yyyy
 *   2   V2              getTomorrow()               tomorrow, dd/MM/yyyy
 *   3   V3              getTodayWithTime()          today, dd/MM/yyyy HH:mm:ss
 *   4   V4              getDesiredFormat(yyyy-MM-dd) today, yyyy-MM-dd
 *   5   V5              getDateFromDays(0)          today, dd-MMM-yy
 *   6   W2              getDateFromDays(1)          tomorrow, dd-MMM-yy
 *   7   W3              getDateFromDays(-1)         yesterday, dd-MMM-yy
 */
public class DateHelperCategoryPartitionTest
{
    //15/01/2020 10:30 AM UTC, the same day at midnight and at 10:45 PM
    private static final long JAN_15_2020_1030 = 1579084200000L;
    private static final long JAN_15_2020_0000 = 1579046400000L;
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

    //===== Unit 1: between methods, 18 frames =====
    @Tag("cp-between")
    @ParameterizedTest(name = "[CP between #{index}] {0}: old={1}, new={2}, format={3}")
    @MethodSource("betweenCases")
    void categoryPartitionBetween(String unit, String old, String newDate, DateFormats format, Long expected)
    {
        checkBetween(unit, old, newDate, format, expected);
    }

    static Stream<Arguments> betweenCases()
    {
        DateFormats dateonly = DateFormats.S_DDMMYYYY;            //dd/MM/yyyy
        DateFormats datetime = DateFormats.S_DDMMYYYYHHMMA;       //dd/MM/yyyy, hh:mma
        DateFormats monthName = DateFormats.D_DDMMyy_N;           //dd-MMM-yy
        return Stream.of(
            Arguments.of("days", "20/01/2020", "15/01/2020", dateonly, 5L),                           //#1 base (A1 B3 C1 D1 E1 F1 G1 L1)
            Arguments.of("hours", "20/01/2020", "15/01/2020", dateonly, 120L),                        //#2 A2
            Arguments.of("minutes", "20/01/2020", "15/01/2020", dateonly, 7200L),                     //#3 A3
            Arguments.of("days", "15/01/2020", "20/01/2020", dateonly, -5L),                          //#4 B1, old - newDate < 0
            Arguments.of("days", "15/01/2020", "15/01/2020", dateonly, 0L),                           //#5 B2
            Arguments.of("days", "20/01/2020, 10:30AM", "15/01/2020, 10:30AM", datetime, 5L),         //#6 C2
            Arguments.of("days", "20-Jan-20", "15-Jan-20", monthName, 5L),                            //#7 C3
            Arguments.of("days", "20-01-2020", "15/01/2020", dateonly, null),                         //#8 D2 [error], days
            Arguments.of("hours", "20-01-2020", "15/01/2020", dateonly, null),                        //#9 D2 [error], hours
            Arguments.of("minutes", "20-01-2020", "15/01/2020", dateonly, null),                      //#10 D2 [error], minutes
            Arguments.of("days", "20/01/2020", "not a date", dateonly, null),                         //#11 E2 [error], days
            Arguments.of("hours", "20/01/2020", "not a date", dateonly, null),                        //#12 E2 [error], hours
            Arguments.of("minutes", "20/01/2020", "not a date", dateonly, null),                      //#13 E2 [error], minutes
            Arguments.of("days", "21/01/2020, 09:00AM", "15/01/2020, 10:30AM", datetime, 5L),         //#14 F2, infeasible with C1 -> C2, 5 d 22 h 30 min
            Arguments.of("days", "02/01/2021", "30/12/2020", dateonly, 3L),                           //#15 G2, year end
            Arguments.of("days", "01/03/2024", "28/02/2024", dateonly, 2L),                           //#16 G3 [single], 29/02/2024 exists
            Arguments.of("days", "31/02/2023", "01/03/2023", dateonly, 2L),                           //#17 L2 [single], 31/02/2023 = 03/03/2023
            Arguments.of("days", "20/01/2020, 10:30AM", "15/01/2020", dateonly, 5L)                   //#18 L3 [single], ", 10:30AM" ignored
        );
    }

    //===== Unit 2: parse one string, 8 frames =====
    @Tag("cp-parse")
    @ParameterizedTest(name = "[CP parse #{index}] {0}")
    @MethodSource("parseCases")
    void categoryPartitionParse(String call, Supplier<Long> parse, long expected, boolean printsParseException)
    {
        checkParse(call, parse, expected, printsParseException);
    }

    static Stream<Arguments> parseCases()
    {
        return Stream.of(
            parse("parseDate(\"15/01/2020\", dd/MM/yyyy)",                                             //#1 base (P1 Q1 R1 S1)
                () -> DateHelper.parseDate("15/01/2020", DateFormats.S_DDMMYYYY), JAN_15_2020_0000, false),
            parse("parseDate(\"15/01/2020, 10:30AM\", dd/MM/yyyy, hh:mma)",                            //#2 R2
                () -> DateHelper.parseDate("15/01/2020, 10:30AM", DateFormats.S_DDMMYYYYHHMMA), JAN_15_2020_1030, false),
            parse("getDateOnly(\"15/01/2020\")",                                                       //#3 P2
                () -> DateHelper.getDateOnly("15/01/2020"), JAN_15_2020_0000, false),
            parse("parseAnyDate(\"15/01/2020\")",                                                      //#4 P3, dd/MM/yyyy is the last format that matches
                () -> DateHelper.parseAnyDate("15/01/2020"), JAN_15_2020_0000, true),
            parse("parseDate(\"not a date\", dd/MM/yyyy)",                                             //#5 Q2 [error], parseDate
                () -> DateHelper.parseDate("not a date", DateFormats.S_DDMMYYYY), 0L, true),
            parse("getDateOnly(\"15-01-2020\")",                                                       //#6 Q2 [error], getDateOnly
                () -> DateHelper.getDateOnly("15-01-2020"), 0L, true),
            parse("parseAnyDate(\"not a date\")",                                                      //#7 Q2 [error], parseAnyDate
                () -> DateHelper.parseAnyDate("not a date"), 0L, true),
            parse("parseAnyDate(\"10:30:15\")",                                                        //#8 S2 [single], hh:mm then hh:mm:ss match, the last wins
                () -> DateHelper.parseAnyDate("10:30:15"), (10 * 3600 + 30 * 60 + 15) * 1000L, true)
        );
    }

    private static Arguments parse(String call, Supplier<Long> parse, long expected, boolean printsParseException)
    {
        return Arguments.of(call, parse, expected, printsParseException);
    }

    //===== Unit 3: format a fixed timestamp, 12 frames =====
    @Tag("cp-format")
    @ParameterizedTest(name = "[CP format #{index}] {0}")
    @MethodSource("formatCases")
    void categoryPartitionFormat(String call, Supplier<String> format, String expected)
    {
        checkFormat(call, format, Pattern.quote(expected));
    }

    static Stream<Arguments> formatCases()
    {
        return Stream.of(
            format("getDateAndTime(15/01/2020 10:30 AM)",                                              //#1 base (M1 T1 N1 U1)
                () -> DateHelper.getDateAndTime(JAN_15_2020_1030), "15/01/2020, 10:30 AM"),
            format("getDateOnly(15/01/2020 10:30 AM)",                                                 //#2 M2
                () -> DateHelper.getDateOnly(JAN_15_2020_1030), "15/01/2020"),
            format("getTimeOnly(15/01/2020 10:30 AM)",                                                 //#3 M3
                () -> DateHelper.getTimeOnly(JAN_15_2020_1030), "10:30 AM"),
            format("getDesiredFormat(yyyy-MM-dd, 15/01/2020 10:30 AM)",                                //#4 M4
                () -> DateHelper.getDesiredFormat(DateFormats.D_YYYYMMDD, JAN_15_2020_1030), "2020-01-15"),
            format("prettifyDate(15/01/2020 10:30 AM)",                                                //#5 M5, not today: date printed
                () -> DateHelper.prettifyDate(JAN_15_2020_1030), "15 Jan 10:30 AM"),
            format("prettifyDate(\"" + JAN_15_2020_1030 + "\")",                                       //#6 M6, not today: date printed
                () -> DateHelper.prettifyDate(String.valueOf(JAN_15_2020_1030)), "15 Jan 10:30 AM"),
            format("getDateAndTime(15/01/2020 10:45 PM)",                                              //#7 T2
                () -> DateHelper.getDateAndTime(JAN_15_2020_2245), "15/01/2020, 10:45 PM"),
            format("getDateAndTime(15/01/2020 midnight)",                                              //#8 T3 [single], midnight is 12 AM
                () -> DateHelper.getDateAndTime(JAN_15_2020_0000), "15/01/2020, 12:00 AM"),
            format("getDesiredFormat(dd-MMM-yy, 15/01/2020 10:30 AM)",                                 //#9 U2
                () -> DateHelper.getDesiredFormat(DateFormats.D_DDMMyy_N, JAN_15_2020_1030), "15-Jan-20"),
            format("getDesiredFormat(yy-MMM-dd, hh:mma, 15/01/2020 10:30 AM)",                         //#10 U3
                () -> DateHelper.getDesiredFormat(DateFormats.D_YYMMDDHHMMA_N, JAN_15_2020_1030), "20-Jan-15, 10:30AM"),
            format("getDesiredFormat(dd/MM/yyyy, hh:mm:ssa, 15/01/2020 10:30 AM)",                     //#11 U4
                () -> DateHelper.getDesiredFormat(DateFormats.S_DDMMYYYYHHMMSSA, JAN_15_2020_1030), "15/01/2020, 10:30:00AM"),
            format("getDesiredFormat(hh:mm, 15/01/2020 10:30 AM)",                                     //#12 U5
                () -> DateHelper.getDesiredFormat(DateFormats.HHMM, JAN_15_2020_1030), "10:30")
        );
    }

    private static Arguments format(String call, Supplier<String> format, String expected)
    {
        return Arguments.of(call, format, expected);
    }

    //Unit 3, N2 frames: today, prettifyDate prints only the time (the exact time is the clock's)
    @Tag("cp-format")
    @ParameterizedTest(name = "[CP format today #{index}] {0}")
    @MethodSource("formatTodayCases")
    void categoryPartitionFormatToday(String call, Supplier<String> format, String expectedRegex)
    {
        checkFormat(call, format, expectedRegex);
    }

    static Stream<Arguments> formatTodayCases()
    {
        String timeOnly = "\\d{2}:\\d{2} (AM|PM)";
        return Stream.of(
            format("prettifyDate(now)",                                                                //#13 N2 (M5)
                () -> DateHelper.prettifyDate(System.currentTimeMillis()), timeOnly),
            format("prettifyDate(\"now\")",                                                            //#14 N2 (M6)
                () -> DateHelper.prettifyDate(String.valueOf(System.currentTimeMillis())), timeOnly)
        );
    }

    //Unit 3, #15 M7: known bug, getDateAndTime(String) passes the String to
    //SimpleDateFormat.format(Object), which only accepts a Date or a Number, so it always throws
    //IllegalArgumentException. Fails on purpose. Excluded from PIT (pom.xml excludedGroups)
    //and from run-analysis.ps1 (-SkipTags known-bug).
    @Tag("known-bug")
    @Test
    void getDateAndTimeFromStringShouldFormat()
    {
        assertEquals("15/01/2020, 10:30 AM",
            assertDoesNotThrow(() -> DateHelper.getDateAndTime(String.valueOf(JAN_15_2020_1030))));
    }

    //===== Unit 4: current date, 7 frames =====
    @Tag("cp-current")
    @ParameterizedTest(name = "[CP current #{index}] {0}")
    @MethodSource("currentCases")
    void categoryPartitionCurrent(String call, Supplier<String> current, String expectedRegex)
    {
        checkFormat(call, current, expectedRegex);
    }

    static Stream<Arguments> currentCases()
    {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        DateTimeFormatter ddMMyyyy = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.US);
        DateTimeFormatter ddMMMyy = DateTimeFormatter.ofPattern("dd-MMM-yy", Locale.US);
        return Stream.of(
            format("getToday()",                                                                       //#1 base (V1 W1)
                DateHelper::getToday, Pattern.quote(today.format(ddMMyyyy))),
            format("getTomorrow()",                                                                    //#2 V2
                DateHelper::getTomorrow, Pattern.quote(today.plusDays(1).format(ddMMyyyy))),
            format("getTodayWithTime()",                                                               //#3 V3
                DateHelper::getTodayWithTime, Pattern.quote(today.format(ddMMyyyy)) + " \\d{2}:\\d{2}:\\d{2}"),
            format("getDesiredFormat(yyyy-MM-dd)",                                                     //#4 V4
                () -> DateHelper.getDesiredFormat(DateFormats.D_YYYYMMDD), Pattern.quote(today.toString())),
            format("getDateFromDays(0)",                                                               //#5 V5
                () -> DateHelper.getDateFromDays(0), Pattern.quote(today.format(ddMMMyy))),
            format("getDateFromDays(1)",                                                               //#6 W2
                () -> DateHelper.getDateFromDays(1), Pattern.quote(today.plusDays(1).format(ddMMMyy))),
            format("getDateFromDays(-1)",                                                              //#7 W3
                () -> DateHelper.getDateFromDays(-1), Pattern.quote(today.minusDays(1).format(ddMMMyy)))
        );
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

    //calls the method of block A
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

    //printsParseException: the ParseException must be printed on System.err, else nothing must be
    private void checkParse(String call, Supplier<Long> parse, long expected, boolean printsParseException)
    {
		long start = System.nanoTime();
        try
        {
            long[] actual = new long[1];
            String err = errOf(() -> actual[0] = parse.get());
            assertEquals(expected, actual[0], call);
            if (printsParseException)
            {
                assertTrue(err.contains("java.text.ParseException"), call + ": the ParseException should be printed on System.err");
            }
            else
            {
                assertEquals("", err, call + ": nothing should be printed on System.err");
            }
        }
        finally
        {
            long elapsed = System.nanoTime() - start;
            totalNanos += elapsed;
            System.err.printf("  (%s) -> %.3f ms%n", call, elapsed / 1_000_000.0);
        }
    }

    //the formatted text must match the expected regex, and nothing must be printed on System.err
    private void checkFormat(String call, Supplier<String> format, String expectedRegex)
    {
		long start = System.nanoTime();
        try
        {
            String[] actual = new String[1];
            String err = errOf(() -> actual[0] = format.get());
            assertNotNull(actual[0], call);
            assertTrue(actual[0].matches(expectedRegex), call + ": \"" + actual[0] + "\" should match " + expectedRegex);
            assertEquals("", err, call + ": nothing should be printed on System.err");
        }
        finally
        {
            long elapsed = System.nanoTime() - start;
            totalNanos += elapsed;
            System.err.printf("  (%s) -> %.3f ms%n", call, elapsed / 1_000_000.0);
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
}
