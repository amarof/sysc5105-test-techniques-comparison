package com.solver;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.time.Duration;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Category-Partition tests for Quadratic, two functional units:
 *   unit 1 = solveQuadratic(a, b, c)  (tag cp-solve, 15 frames)
 *   unit 2 = main(String[])           (tag cp-main, 10 frames), the interactive loop that
 *            reads and validates the user's input (validateInput) and calls unit 1.
 *
 * ===== Unit 1: solveQuadratic(a, b, c) =====
 *
 * Step 1, unit and inputs:
 *   unit = Quadratic.solveQuadratic(double a, double b, double c), inputs = a, b, c
 *   (no environment). Output = the roots printed on System.out, or NotEnoughPrecisionException.
 *
 * Steps 2-3, characteristics, blocks and constraints (base choice in *):
 *   A (a):      A1 a < 0, A2 a = 0 [error], A3 a > 0 *
 *   B (b):      B1 b < 0 *, B2 b = 0, B3 b > 0
 *   C (c):      C1 c < 0, C2 c = 0 [error], C3 c > 0 *
 *   D (discriminant b*b - 4*a*c, as COMPUTED in double):
 *               D1 > 0 *, D2 = 0, D3 < 0,
 *               D4 b*b swallows 4ac: equal to b*b with a, c != 0 [error]
 *               D5 overflow: b*b and 4ac both infinite, Infinity - Infinity = NaN [error]
 *               D6 finite but above Double.MAX_VALUE / 2, the last values before overflow [single]
 *   E (root form):
 *               E1 integer roots *, E2 non-integer roots,
 *               E3 complex roots with |a| != 1 [single]
 *   [error]  a = 0, c = 0, D4 and D5 all make the solver throw (discriminant == b*b or NaN):
 *            each is tested once, alone, instead of being combined with every other block.
 *            D4 and D5 are separate blocks because they take different branches of
 *            "Double.isNaN(discriminant) || discriminant == b*b" (line 33): one D4/D5
 *            block tested once would leave the other cause untested.
 *   [single] E3 is a special case tested once: it is the only frame where 2*a != a/2
 *            in the complex branch (lines 39 and 40). E3 is not disjoint from E1/E2
 *            (frame 14 also has integer parts), it is kept as a [single] special case.
 *   D and E are DERIVED from a, b and c, so some frames are infeasible (see step 6).
 *   D is defined on the computed value, so D4 and D5 (precision loss) do not overlap D1.
 *
 * Step 4, boundaries:
 *   a = 0 and c = 0: on-point 0 (throws), off-points the base values 1 and 6.
 *   discriminant sign: on-point D2 (1, -2, 1), off-points D1 (1, -5, 6) and D3 (1, -4, 5).
 *   discriminant overflow: D5 is beyond the boundary (NaN, throws), D6 is just inside it
 *   (1.44e308, still finite): the solver must still give the roots.
 *
 *   D6 was added in the improvement step of 2026-12-10: the mutant of sqrtByNewton that
 *   changes the first guess (1 + value) / 2 into (1 + value) * 2 (line 80) survived every
 *   suite. It only differs when (1 + value) * 2 overflows, i.e. for a discriminant above
 *   Double.MAX_VALUE / 2: the first guess is then Infinity and the loop never ends.
 *
 * Steps 5-6, frames by Base Choice: base frame (A3, B1, C3, D1, E1), then one block
 * changed at a time. Changing B to B2 with a > 0 and c > 0 gives -4ac < 0, so D1 is
 * infeasible. There are two ways to make it feasible, and both are kept because they
 * reach different code:
 *   frame 4: change D to D3 (complex roots, the only frame with a real part of 0, line 43);
 *   frame 5: change C to C1 (real roots with b = 0, the only frame where sign(0) is used:
 *            sign(0) must be -1, kills the "b > 0 -> b >= 0" mutant on line 68).
 *
 *   #   varied          frame                 (a, b, c)       expected
 *   1   base            A3 B1 C3 D1 E1        (1, -5, 6)      x1 = 3, x2 = 2
 *   2   A1              A1 B1 C3 D1 E1        (-1, -5, 6)     x1 = -6, x2 = 1
 *   3   A2 [error]      A2                    (0, -5, 6)      throws
 *   4   B2 (D1 -> D3)   A3 B2 C3 D3 E1        (1, 0, 4)       x1 = 2i, x2 = -2i
 *   5   B2 (C3 -> C1)   A3 B2 C1 D1 E1        (1, 0, -4)      x1 = 2, x2 = -2
 *   6   B3              A3 B3 C3 D1 E1        (1, 5, 6)       x1 = -3, x2 = -2
 *   7   C1              A3 B1 C1 D1 E1        (1, -1, -6)     x1 = 3, x2 = -2
 *   8   C2 [error]      C2                    (1, -5, 0)      throws
 *   9   D2 (boundary)   A3 B1 C3 D2 E1        (1, -2, 1)      x1 = 1 (double root printed once)
 *   10  D3              A3 B1 C3 D3 E1        (1, -4, 5)      x1 = 2 + i, x2 = 2 - i
 *   11  D4 [error]      D4                    (1, 1e10, 1)    throws (1e20 - 4 == 1e20 in double)
 *   12  D5 [error]      D5                    (MAX, MAX, MAX) throws (Infinity - Infinity = NaN)
 *   13  E2              A3 B1 C3 D1 E2        (2, -5, 2)      x1 = 2, x2 = 0.5
 *   14  E3 [single]     A3 B1 C3 D3 E3        (2, -4, 4)      x1 = 1 + i, x2 = 1 - i
 *   15  D6 [single]     A1 B2 C3 D6 E2        (-1.2e154, 0, 3e153)  x1 = -0.5, x2 = 0.5 (tolerance 1e-9)
 *   (MAX = Double.MAX_VALUE)
 *   Frame 15: -4ac = 1.44e308 and c / |a| = 0.25, so the roots are -0.5 and 0.5. At this
 *   scale Newton's result is exact to the last bits only, so the roots are compared with a
 *   tolerance instead of the exact text (the printed value may be -0.5000000000000001).
 *
 * Step 7, test cases: the expected outputs are worked out by hand from the algorithm
 * (q = -0.5 * (b + sign(b) * sqrt(discriminant)), x1 = q / a, x2 = c / q), not computed
 * by the solver.
 *
 * ===== Unit 2: main(String[]) =====
 *
 * Step 1, unit and inputs: the tokens typed on System.in (read with Scanner.next()):
 *   the values for a, b and c, then the answer to "Would you like to try again? [y/n]".
 *   Output = the whole console text on System.out.
 *
 * Steps 2-3, characteristics, blocks and constraints (base choice in *):
 *   F (token for a):      F1 valid non-zero number *, F2 "0" [error],
 *                         F3 not a number "abc" [error], F4 too large "1e400" [error]
 *   G (tokens for b, c):  G1 valid numbers *, G2 not a number [error], G3 too large [error]
 *   H (solve outcome):    H1 roots printed *, H2 precision failure [error]
 *   I (answer):           I1 "n", quit *, I2 "y", loop again [single]
 *   J (format of the valid number tokens, checked by validateInput):
 *                         J1 integers *, J2 with a decimal point (line 124),
 *                         J3 e-notation as Java prints it, e.g. "1.0E7" (line 127)
 *   [error] after an input error main() asks for 'a' again, so every error frame then
 *           types the base equation and "n" (main() crashes if the input runs out).
 *   G2 is tested on b and G3 on c, so both prompts' error paths are reached.
 *   "1e10" is rejected by validateInput (it prints as 1.0E10), so H2 uses "10000000000".
 *
 *   J was added after the first analysis: with integer tokens only, the decimal and
 *   e-notation branches of validateInput (lines 124 and 127) were never reached.
 *
 * Steps 5-6, frames by Base Choice: base session (F1, G1, H1, I1, J1) = "1 -5 6 n".
 * J2 and J3 keep the base equation scaled so the roots stay 3 and 2.
 *
 *   #   varied          tokens                       expected console (after the welcome)
 *   1   base            1 -5 6 n                     a, b, c, roots, again?, bye
 *   2   F2 [error]      0 / 1 -5 6 n                 a, 'a' cannot be zero!, then base
 *   3   F3 [error]      abc / 1 -5 6 n               a, not allowed, then base
 *   4   F4 [error]      1e400 / 1 -5 6 n             a, too large or too small, then base
 *   5   G2 [error]      1 abc / 1 -5 6 n             a, b, not allowed, then base
 *   6   G3 [error]      1 -5 1e400 / 1 -5 6 n        a, b, c, too large or too small, then base
 *   7   H2 [error]      1 10000000000 1 n            a, b, c, failed to find a solution, again?, bye
 *   8   I2 [single]     1 -5 6 y 1 -5 6 n            the base session twice, then bye
 *   9   J2              0.5 -2.5 3 n                 a, b, c, x1 = 3, x2 = 2, again?, bye
 *   10  J3              1.0E7 -50000000 60000000 n   a, b, c, x1 = 3, x2 = 2, again?, bye
 *
 * Step 7, test cases: the oracle is the EXACT console text, built from the messages of
 * main(), so a removed or extra message, a wrong order or a wrong loop is detected.
 */
public class QuadraticCategoryPartitionTest
{
    private final PrintStream originalOut = System.out;
    private ByteArrayOutputStream output;
	private static long totalNanos = 0;

	@AfterAll
	static void printTotalTime() {
		System.err.printf("Total execution time: %.3f ms%n", totalNanos / 1_000_000.0);
		totalNanos = 0;
	}

    @BeforeEach
    void captureOutput()
    {
        output = new ByteArrayOutputStream();
        System.setOut(new PrintStream(output));
    }

    @AfterEach
    void restoreOutput()
    {
        System.setOut(originalOut);
    }

    //Category-Partition, frames 1 to 14: base choice, then one block changed at a time,
    //[error] blocks tested once alone, E3 [single] tested once
    @Tag("cp-solve")
    @ParameterizedTest(name = "[CP solve #{index}] a={0}, b={1}, c={2}")
    @MethodSource("categoryPartitionCases")
    void categoryPartition(double a, double b, double c, String expected)
    {
        checkSolve(a, b, c, expected);
    }

    static Stream<Arguments> categoryPartitionCases()
    {
        return Stream.of(
            Arguments.of(1.0, -5.0, 6.0, "x1 = 3\nx2 = 2"),             //#1 base (A3 B1 C3 D1 E1)
            Arguments.of(-1.0, -5.0, 6.0, "x1 = -6\nx2 = 1"),           //#2 A1 (A1 B1 C3 D1 E1)
            Arguments.of(0.0, -5.0, 6.0, null),                         //#3 A2 [error], a = 0
            Arguments.of(1.0, 0.0, 4.0, "x1 = 2i\nx2 = -2i"),           //#4 B2, infeasible with D1 -> D3 (A3 B2 C3 D3 E1)
            Arguments.of(1.0, 0.0, -4.0, "x1 = 2\nx2 = -2"),            //#5 B2, infeasible with D1 -> C1 (A3 B2 C1 D1 E1), sign(0)
            Arguments.of(1.0, 5.0, 6.0, "x1 = -3\nx2 = -2"),            //#6 B3 (A3 B3 C3 D1 E1)
            Arguments.of(1.0, -1.0, -6.0, "x1 = 3\nx2 = -2"),           //#7 C1 (A3 B1 C1 D1 E1)
            Arguments.of(1.0, -5.0, 0.0, null),                         //#8 C2 [error], c = 0
            Arguments.of(1.0, -2.0, 1.0, "x1 = 1"),                     //#9 D2 boundary, double root (A3 B1 C3 D2 E1)
            Arguments.of(1.0, -4.0, 5.0, "x1 = 2 + i\nx2 = 2 - i"),     //#10 D3, imaginary part 1 not printed (A3 B1 C3 D3 E1)
            Arguments.of(1.0, 1e10, 1.0, null),                         //#11 D4 [error], b^2 swallows 4ac
            Arguments.of(Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE, null), //#12 D5 [error], overflow -> NaN
            Arguments.of(2.0, -5.0, 2.0, "x1 = 2\nx2 = 0.5"),           //#13 E2, non-integer root (A3 B1 C3 D1 E2)
            Arguments.of(2.0, -4.0, 4.0, "x1 = 1 + i\nx2 = 1 - i")      //#14 E3 [single], complex with |a| != 1 (A3 B1 C3 D3 E3)
        );
    }

    //Frame 15, D6 [single]: discriminant finite but above Double.MAX_VALUE / 2 (see the header).
    //Kills the "(1 + value) / 2 -> (1 + value) * 2" mutant of sqrtByNewton (line 80): its first
    //guess overflows to Infinity and the loop never ends, so the call is stopped after 2 s.
    @Tag("cp-solve")
    @Test
    @DisplayName("[CP solve #15] a=-1.2E154, b=0.0, c=3.0E153")
    void categoryPartitionNearOverflow()
    {
        long start = System.nanoTime();
        try
        {
            assertTimeoutPreemptively(Duration.ofSeconds(2),
                () -> Quadratic.solveQuadratic(-1.2e154, 0.0, 3e153),
                "solveQuadratic must return for a finite discriminant");
            String[] lines = output.toString().trim().replace("\r\n", "\n").split("\n");
            assertEquals(2, lines.length, "two distinct real roots");
            assertTrue(lines[0].startsWith("x1 = "), lines[0]);
            assertTrue(lines[1].startsWith("x2 = "), lines[1]);
            assertEquals(-0.5, Double.parseDouble(lines[0].substring("x1 = ".length())), 1e-9, "x1");
            assertEquals(0.5, Double.parseDouble(lines[1].substring("x2 = ".length())), 1e-9, "x2");
        }
        finally
        {
            long elapsed = System.nanoTime() - start;
            totalNanos += elapsed;
            System.err.printf("  (a=-1.2e154, b=0.0, c=3.0e153) -> %.3f ms%n", elapsed / 1_000_000.0);
        }
    }

    //messages printed by main(), copied from Quadratic.java
    private static final String WELCOME = "Welcome to Quadratic Equation Solver.\n"
        + "A quadratic equation can be written in the form ax^2 + bx + c = 0, where x is an unknown, a, b, and c are constants, and a is not zero.\n"
        + "Given values for a, b, and c, this program will produce the two roots of the equation. Both real and complex roots are supported, but not complex coefficients.\n"
        + "Press Ctrl+C to quit at any time.";
    private static final String ENTER_A = "Enter a value for 'a':";
    private static final String ENTER_B = "Enter a value for 'b':";
    private static final String ENTER_C = "Enter a value for 'c':";
    private static final String A_ZERO = "'a' cannot be zero!";
    private static final String TOO_LARGE = "The value you entered is too large or too small! Please enter a value between "
        + Double.MIN_VALUE + " and " + Double.MAX_VALUE + ".";
    private static final String NOT_A_NUMBER = "The value you entered is not allowed! Please enter a number. E.g. 4, 0.3, -12";
    private static final String FAILED = "Failed to find an accurate solution! This can happen when the values are too"
        + " big, a is too close to zero, or b^2 is much bigger than 4ac.";
    private static final String AGAIN = "Would you like to try again? [y/n]";
    private static final String BYE = "Thank you for using Quadratic Equation Solver!";
    //the base equation 1, -5, 6 (frame 1 of unit 1)
    private static final String ROOTS = "x1 = 3\nx2 = 2";

    //Category-Partition of main(), 10 frames: base session, then one block changed at a time,
    //[error] blocks tested once alone, I2 [single] tested once
    @Tag("cp-main")
    @ParameterizedTest(name = "[CP main #{index}] tokens: {0}")
    @MethodSource("mainCases")
    void categoryPartitionMain(String tokens, String expected)
    {
        checkMain(tokens, expected);
    }

    static Stream<Arguments> mainCases()
    {
        return Stream.of(
            Arguments.of("1 -5 6 n",                                                   //#1 base (F1 G1 H1 I1)
                console(ENTER_A, ENTER_B, ENTER_C, ROOTS, AGAIN, BYE)),
            Arguments.of("0 1 -5 6 n",                                                 //#2 F2 [error], a = 0
                console(ENTER_A, A_ZERO, ENTER_A, ENTER_B, ENTER_C, ROOTS, AGAIN, BYE)),
            Arguments.of("abc 1 -5 6 n",                                               //#3 F3 [error], a not a number
                console(ENTER_A, NOT_A_NUMBER, ENTER_A, ENTER_B, ENTER_C, ROOTS, AGAIN, BYE)),
            Arguments.of("1e400 1 -5 6 n",                                             //#4 F4 [error], a too large
                console(ENTER_A, TOO_LARGE, ENTER_A, ENTER_B, ENTER_C, ROOTS, AGAIN, BYE)),
            Arguments.of("1 abc 1 -5 6 n",                                             //#5 G2 [error], b not a number
                console(ENTER_A, ENTER_B, NOT_A_NUMBER, ENTER_A, ENTER_B, ENTER_C, ROOTS, AGAIN, BYE)),
            Arguments.of("1 -5 1e400 1 -5 6 n",                                        //#6 G3 [error], c too large
                console(ENTER_A, ENTER_B, ENTER_C, TOO_LARGE, ENTER_A, ENTER_B, ENTER_C, ROOTS, AGAIN, BYE)),
            Arguments.of("1 10000000000 1 n",                                          //#7 H2 [error], b^2 swallows 4ac
                console(ENTER_A, ENTER_B, ENTER_C, FAILED, AGAIN, BYE)),
            Arguments.of("1 -5 6 y 1 -5 6 n",                                          //#8 I2 [single], loop again
                console(ENTER_A, ENTER_B, ENTER_C, ROOTS, AGAIN, ENTER_A, ENTER_B, ENTER_C, ROOTS, AGAIN, BYE)),
            Arguments.of("0.5 -2.5 3 n",                                               //#9 J2, decimal tokens (base equation / 2)
                console(ENTER_A, ENTER_B, ENTER_C, ROOTS, AGAIN, BYE)),
            Arguments.of("1.0E7 -50000000 60000000 n",                                 //#10 J3, e-notation token (base equation * 1e7)
                console(ENTER_A, ENTER_B, ENTER_C, ROOTS, AGAIN, BYE))
        );
    }

    //the whole console expected from main(): the welcome message, then the given lines
    private static String console(String... lines)
    {
        return WELCOME + "\n" + String.join("\n", lines);
    }

    //types the tokens (one per line) into main() and compares the whole console text
    private void checkMain(String tokens, String expected)
    {
        InputStream originalIn = System.in;
		long start = System.nanoTime();
        try
        {
            System.setIn(new ByteArrayInputStream((tokens.replace(' ', '\n') + "\n").getBytes()));
            assertDoesNotThrow(() -> Quadratic.main(new String[0]), "main() with tokens: " + tokens);
            String actual = output.toString().trim().replace("\r\n", "\n");
            assertEquals(expected, actual, "console for tokens: " + tokens);
        }
        finally
        {
            long elapsed = System.nanoTime() - start;
            totalNanos += elapsed;
            System.setIn(originalIn);
            System.err.printf("  (main: %s) -> %.3f ms%n", tokens, elapsed / 1_000_000.0);
        }
    }

    //expected == null means the solver should throw NotEnoughPrecisionException
    private void checkSolve(double a, double b, double c, String expected)
    {
		long start = System.nanoTime();
        try
        {
            if (expected == null)
            {
                assertThrows(NotEnoughPrecisionException.class,
                    () -> Quadratic.solveQuadratic(a, b, c),
                    "should throw for a=" + a + ", b=" + b + ", c=" + c);
                return;
            }

            assertDoesNotThrow(() -> Quadratic.solveQuadratic(a, b, c));
            String actual = output.toString().trim().replace("\r\n", "\n");
            assertEquals(expected, actual);
        }
        finally
        {
            long elapsed = System.nanoTime() - start;
            totalNanos += elapsed;
            //each case time, we use err to not pollute the out used for checks
            System.err.printf("  (a=%.1f, b=%.1f, c=%.1f) -> %.3f ms%n", a, b, c, elapsed / 1_000_000.0);
        }
    }
}
