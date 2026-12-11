package com.solver;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Metamorphic tests for Quadratic. No expected output is written by hand: each test runs a
 * SEED input and a FOLLOW-UP input built from it, and checks a Metamorphic Relation (MR)
 * between the two outputs.
 *
 * ===== solveQuadratic(a, b, c) =====
 *
 * Behaviour of one run = the printed roots, or "throws NotEnoughPrecisionException".
 *
 *   MR1 scaling      (a, b, c) -> (2a, 2b, 2c)
 *                    same behaviour: identical console text, or both throw.
 *                    k = 2 so every intermediate value is scaled EXACTLY in binary
 *                    floating point (k = 2.5 would add round-off, so the text could differ).
 *   MR2 negate b     (a, b, c) -> (a, -b, c)
 *                    roots negated: {r1, r2} -> {-r1, -r2} (as a set, complex pairs
 *                    stay conjugate), or both throw.
 *   MR3 shift        (a, b, c) -> (a, b - 2as, as^2 - bs + c), s = 1.5
 *                    roots shifted: {r1, r2} -> {r1 + s, r2 + s}, or both throw.
 *                    Not applied to c = 0 and precision-loss seeds: the shift changes c,
 *                    so the follow-up is no longer an error case.
 *   MR4 reversal     (a, b, c) -> (c, b, a)
 *                    reciprocal roots: {r1, r2} -> {1/r1, 1/r2}, or both throw.
 * Roots are compared as sets with a relative tolerance of 1e-6 (Newton's method stops at
 * an absolute error of 1e-8, and the decimal text is rounded).
 *
 * Seeds (from the guidelines, plus the error classes so the failure path is related too):
 *   (1, -5, 6) distinct real roots, (-2, 5, -2) a < 0 and a decimal root,
 *   (1, -2, 1) double root, (2, -4, 4) complex roots with |a| != 1,
 *   (0, -5, 6) a = 0, (1, -5, 0) c = 0, (1, 1e10, 1) b^2 swallows 4ac,
 *   (MAX, MAX, MAX) overflow to NaN.
 *   (-2, 5, -2) and (1, -2, 1) are palindromes: MR4 maps them to themselves.
 *   (1, 0, 4) complex roots with a real part of 0, added in the improvement step of
 *   2026-12-10: without a seed with b = 0, the "real part is 0" outcome of lines 43 and 46
 *   was never taken (2 branches missed). It is a seed of MR1 to MR4.
 *
 * ===== main(String[]) (added to the guidelines, so the suite has the same scope as the
 * other Quadratic suites) =====
 *
 * Behaviour of one run = the whole console text of a session (the tokens typed, one per line).
 *
 *   MR5 invalid token   seed session S -> an invalid token (abc, 1e400, 0) typed first for
 *                       a, b or c, then S. The follow-up console is the seed console with k
 *                       extra lines after the welcome: the prompts answered before the
 *                       invalid token, then ONE message line; everything else is identical.
 *   MR6 repeat          "S n" -> "S y S n": the session block (prompts, roots, "try again?")
 *                       appears twice, the welcome and the goodbye once.
 *   MR7 spelling        the same values typed another way ("1" / "1.0", "10000000" / "1.0E7")
 *                       give the identical console text.
 *   MR8 main vs solve   the lines main() prints between the 'c' prompt and "try again?"
 *                       are exactly what solveQuadratic prints for the same values, or ONE
 *                       message line when solveQuadratic throws.
 * The welcome message is 4 lines and the goodbye is the last line (from the specification
 * of main); the text of the messages themselves is never written in the tests.
 */
public class QuadraticMetamorphicTest
{
    private static final double TOL = 1e-6;
    private static final String THROWS = "throws NotEnoughPrecisionException";
    private static final int WELCOME_LINES = 4;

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

    //valid seeds of the guidelines: distinct, a < 0 with a decimal root, double, complex
    static Stream<Arguments> validSeeds()
    {
        return Stream.of(
            Arguments.of(1.0, -5.0, 6.0),       //distinct real roots 3, 2
            Arguments.of(-2.0, 5.0, -2.0),      //a < 0, roots 2, 0.5
            Arguments.of(1.0, -2.0, 1.0),       //double root 1
            Arguments.of(2.0, -4.0, 4.0),       //complex roots 1 +- i, |a| != 1
            Arguments.of(1.0, 0.0, 4.0)         //b = 0: complex roots +-2i with a real part of 0 (lines 43, 46)
        );
    }

    //valid seeds and every error class
    static Stream<Arguments> allSeeds()
    {
        return Stream.concat(validSeeds(), Stream.of(
            Arguments.of(0.0, -5.0, 6.0),                                           //a = 0
            Arguments.of(1.0, -5.0, 0.0),                                           //c = 0
            Arguments.of(1.0, 1e10, 1.0),                                           //b^2 swallows 4ac
            Arguments.of(Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE)      //overflow to NaN
        ));
    }

    //valid seeds and a = 0, the only error class that stays an error after a shift
    static Stream<Arguments> shiftSeeds()
    {
        return Stream.concat(validSeeds(), Stream.of(Arguments.of(0.0, -5.0, 6.0)));
    }

    //MR1: (a, b, c) -> (2a, 2b, 2c), identical behaviour
    @Tag("mr1-scaling")
    @ParameterizedTest(name = "[MR1 scaling #{index}] a={0}, b={1}, c={2}")
    @MethodSource("allSeeds")
    void mr1Scaling(double a, double b, double c)
    {
        timed("MR1", a, b, c, () ->
        {
            String seed = solve(a, b, c);
            String followUp = solve(2 * a, 2 * b, 2 * c);
            assertEquals(seed, followUp, "scaling by 2 must not change the behaviour");
        });
    }

    //MR2: (a, b, c) -> (a, -b, c), roots negated
    @Tag("mr2-negate-b")
    @ParameterizedTest(name = "[MR2 negate b #{index}] a={0}, b={1}, c={2}")
    @MethodSource("allSeeds")
    void mr2NegateB(double a, double b, double c)
    {
        timed("MR2", a, b, c, () ->
        {
            String seed = solve(a, b, c);
            String followUp = solve(a, -b, c);
            assertRelated(seed, followUp, r -> new double[] {-r[0], -r[1]}, "negating b must negate the roots");
        });
    }

    //MR3: (a, b, c) -> (a, b - 2as, as^2 - bs + c), roots shifted by s
    @Tag("mr3-shift")
    @ParameterizedTest(name = "[MR3 shift #{index}] a={0}, b={1}, c={2}")
    @MethodSource("shiftSeeds")
    void mr3Shift(double a, double b, double c)
    {
        double s = 1.5;
        timed("MR3", a, b, c, () ->
        {
            String seed = solve(a, b, c);
            String followUp = solve(a, b - 2 * a * s, a * s * s - b * s + c);
            assertRelated(seed, followUp, r -> new double[] {r[0] + s, r[1]}, "the shift must move the roots by " + s);
        });
    }

    //MR4: (a, b, c) -> (c, b, a), reciprocal roots
    @Tag("mr4-reverse")
    @ParameterizedTest(name = "[MR4 reverse #{index}] a={0}, b={1}, c={2}")
    @MethodSource("allSeeds")
    void mr4Reverse(double a, double b, double c)
    {
        timed("MR4", a, b, c, () ->
        {
            String seed = solve(a, b, c);
            String followUp = solve(c, b, a);
            assertRelated(seed, followUp, r ->
            {
                double norm = r[0] * r[0] + r[1] * r[1];
                return new double[] {r[0] / norm, -r[1] / norm};
            }, "reversing the coefficients must invert the roots");
        });
    }

    //seed sessions for main(): one equation of each kind, then "n"
    static Stream<Arguments> sessionSeeds()
    {
        return Stream.of(
            Arguments.of("1 -5 6"),             //distinct real roots
            Arguments.of("1 -2 1"),             //double root
            Arguments.of("2 -4 4")              //complex roots
        );
    }

    //MR5: an invalid token for a, b or c before the seed session adds the prompts answered
    //before it and ONE message line after the welcome, the rest of the console is identical
    @Tag("mr5-main-invalid")
    @ParameterizedTest(name = "[MR5 invalid token #{index}] {0}")
    @MethodSource("sessionSeeds")
    void mr5InvalidToken(String equation)
    {
        timed("MR5 " + equation, () ->
        {
            List<String> seed = runMain(equation + " n");
            //prefix typed before the seed session, and number of prompts it answers
            String[][] prefixes = {
                {"abc", "1"}, {"1e400", "1"}, {"0", "1"},       //invalid a
                {"1 abc", "2"}, {"1 1e400", "2"},              //invalid b
                {"1 -5 abc", "3"}, {"1 -5 1e400", "3"}         //invalid c
            };
            for (String[] prefix : prefixes)
            {
                List<String> followUp = runMain(prefix[0] + " " + equation + " n");
                int prompts = Integer.parseInt(prefix[1]);
                String which = "prefix \"" + prefix[0] + "\": ";
                assertEquals(seed.size() + prompts + 1, followUp.size(), which + "prompts answered + one message line");
                assertEquals(seed.subList(0, WELCOME_LINES), followUp.subList(0, WELCOME_LINES), which + "same welcome");
                assertEquals(seed.subList(WELCOME_LINES, WELCOME_LINES + prompts),
                    followUp.subList(WELCOME_LINES, WELCOME_LINES + prompts), which + "the same prompts are asked first");
                assertFalse(seed.contains(followUp.get(WELCOME_LINES + prompts)), which + "the extra line is a new message");
                assertEquals(seed.subList(WELCOME_LINES, seed.size()),
                    followUp.subList(WELCOME_LINES + prompts + 1, followUp.size()), which + "then the seed session");
            }
        });
    }

    //MR6: "S n" -> "S y S n", the session block appears twice
    @Tag("mr6-main-repeat")
    @ParameterizedTest(name = "[MR6 repeat #{index}] {0}")
    @MethodSource("sessionSeeds")
    void mr6Repeat(String equation)
    {
        timed("MR6 " + equation, () ->
        {
            List<String> seed = runMain(equation + " n");
            List<String> followUp = runMain(equation + " y " + equation + " n");
            List<String> expected = new ArrayList<>(seed.subList(0, seed.size() - 1));     //welcome + block
            expected.addAll(seed.subList(WELCOME_LINES, seed.size()));                    //block + goodbye
            assertEquals(expected, followUp, "answering y must repeat the session block");
        });
    }

    //MR7: the same values typed another way give the identical console
    @Tag("mr7-main-spelling")
    @ParameterizedTest(name = "[MR7 spelling #{index}] {0} / {1}")
    @MethodSource("spellingCases")
    void mr7Spelling(String seedTokens, String followUpTokens)
    {
        timed("MR7 " + followUpTokens, () ->
            assertEquals(runMain(seedTokens + " n"), runMain(followUpTokens + " n"), "same values, same console"));
    }

    static Stream<Arguments> spellingCases()
    {
        return Stream.of(
            Arguments.of("1 -5 6", "1.0 -5.0 6.0"),                            //decimal point (validateInput line 124)
            Arguments.of("10000000 -50000000 60000000", "1.0E7 -5.0E7 6.0E7")  //e-notation (validateInput line 127)
        );
    }

    //MR8: main() prints exactly what solveQuadratic prints, or one message when it throws
    @Tag("mr8-main-solve")
    @ParameterizedTest(name = "[MR8 main vs solve #{index}] {0}")
    @MethodSource("mainSolveCases")
    void mr8MainVsSolve(String tokens, double a, double b, double c)
    {
        timed("MR8 " + tokens, () ->
        {
            String solved = solve(a, b, c);
            List<String> console = runMain(tokens + " n");
            //welcome, then the 3 prompts, then the result lines, then "try again?" and the goodbye
            List<String> result = console.subList(WELCOME_LINES + 3, console.size() - 2);
            if (solved.equals(THROWS))
            {
                assertEquals(1, result.size(), "one message line when solveQuadratic throws, got " + result);
                assertFalse(result.get(0).startsWith("x1 = "), "the message is not a root");
            }
            else
            {
                assertEquals(Arrays.asList(solved.split("\n")), result, "main() must print the roots of solveQuadratic");
            }
        });
    }

    static Stream<Arguments> mainSolveCases()
    {
        return Stream.of(
            Arguments.of("1 -5 6", 1.0, -5.0, 6.0),
            Arguments.of("-2 5 -2", -2.0, 5.0, -2.0),
            Arguments.of("1 -2 1", 1.0, -2.0, 1.0),
            Arguments.of("2 -4 4", 2.0, -4.0, 4.0),
            Arguments.of("1 10000000000 1", 1.0, 1e10, 1.0)        //b^2 swallows 4ac ("1e10" is refused by validateInput)
        );
    }

    //behaviour of solveQuadratic: the printed text, or THROWS
    private String solve(double a, double b, double c)
    {
        output.reset();
        try
        {
            Quadratic.solveQuadratic(a, b, c);
            return output.toString().trim().replace("\r\n", "\n");
        }
        catch (NotEnoughPrecisionException e)
        {
            return THROWS;
        }
    }

    //console lines of one main() session, the tokens typed one per line
    private List<String> runMain(String tokens)
    {
        InputStream originalIn = System.in;
        output.reset();
        try
        {
            System.setIn(new ByteArrayInputStream((tokens.replace(' ', '\n') + "\n").getBytes()));
            assertDoesNotThrow(() -> Quadratic.main(new String[0]), "main() with tokens: " + tokens);
            return Arrays.asList(output.toString().trim().replace("\r\n", "\n").split("\n"));
        }
        finally
        {
            System.setIn(originalIn);
        }
    }

    private interface RootMap
    {
        double[] apply(double[] root);
    }

    //both throw, or the follow-up roots are the seed roots mapped by the relation (as sets)
    private static void assertRelated(String seed, String followUp, RootMap relation, String message)
    {
        if (seed.equals(THROWS) || followUp.equals(THROWS))
        {
            assertEquals(seed, followUp, message + ": both must throw");
            return;
        }
        double[][] seedRoots = parseRoots(seed);
        double[][] expected = {relation.apply(seedRoots[0]), relation.apply(seedRoots[1])};
        double[][] actual = parseRoots(followUp);
        boolean direct = close(expected[0], actual[0]) && close(expected[1], actual[1]);
        boolean swapped = close(expected[0], actual[1]) && close(expected[1], actual[0]);
        assertTrue(direct || swapped, message + ": seed \"" + seed.replace("\n", ", ") + "\" follow-up \""
            + followUp.replace("\n", ", ") + "\" expected " + Arrays.deepToString(expected));
    }

    private static boolean close(double[] r1, double[] r2)
    {
        return near(r1[0], r2[0]) && near(r1[1], r2[1]);
    }

    private static boolean near(double expected, double actual)
    {
        return Math.abs(expected - actual) <= TOL * Math.max(1.0, Math.abs(expected));
    }

    //"x1 = ..." and, unless the root is double, "x2 = ...", as {real, imaginary} pairs
    private static double[][] parseRoots(String text)
    {
        String[] lines = text.split("\n");
        double[] r1 = parseRoot(lines[0].substring("x1 = ".length()));
        double[] r2 = lines.length > 1 ? parseRoot(lines[1].substring("x2 = ".length())) : r1;
        return new double[][] {r1, r2};
    }

    //one root as printed by solveQuadratic: "re", "re + IMi", "re - IMi", "IMi" or "-IMi",
    //where IM is left out when it is 1 (Quadratic.java lines 42 to 48)
    private static double[] parseRoot(String root)
    {
        if (!root.endsWith("i"))
        {
            return new double[] {Double.parseDouble(root), 0.0};
        }
        String body = root.substring(0, root.length() - 1);        //no trim: "2 + " keeps its " + "
        int plus = body.indexOf(" + ");
        if (plus >= 0)
        {
            return new double[] {Double.parseDouble(body.substring(0, plus)), imaginary(body.substring(plus + 3))};
        }
        int minus = body.indexOf(" - ");
        if (minus >= 0)
        {
            return new double[] {Double.parseDouble(body.substring(0, minus)), -imaginary(body.substring(minus + 3))};
        }
        if (body.startsWith("-"))                                   //real part 0, x2 = "-" + IM + "i"
        {
            return new double[] {0.0, -imaginary(body.substring(1))};
        }
        return new double[] {0.0, imaginary(body)};                 //real part 0, x1 = IM + "i"
    }

    private static double imaginary(String im)
    {
        return im.isEmpty() ? 1.0 : Double.parseDouble(im);
    }

    private void timed(String mr, double a, double b, double c, Runnable check)
    {
        timed(String.format("%s a=%s, b=%s, c=%s", mr, a, b, c), check);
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
