package com.solver;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Combinatorial tests for Quadratic.solveQuadratic(a, b, c).
 *
 * Input model:
 *   A (a):     A1 a < 0, A2 a = 0 (error), A3 a > 0
 *   B (b):     B1 b < 0, B2 b = 0, B3 b > 0
 *   C (c):     C1 c < 0, C2 c = 0 (error), C3 c > 0
 *   D (scale): D1 small ints, D2 decimals, D3 extreme values / precision loss
 *
 * a = 0 and c = 0 both give discriminant == b*b, so the solver throws
 * NotEnoughPrecisionException for them.
 */
public class QuadraticCombinatorialTest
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

    //Pairwise, 9 cases: every pair of blocks in (A,B), (A,C) and (B,C) shows up at least once
    @Tag("pairwise")
    @ParameterizedTest(name = "[Pairwise #{index}] a={0}, b={1}, c={2}")
    @MethodSource("pairwiseCases")
    void pairwise(double a, double b, double c, String expected)
    {
        checkSolve(a, b, c, expected);
    }

    static Stream<Arguments> pairwiseCases()
    {
        return Stream.of(
            Arguments.of(-1.0, -5.0, -6.0, "x1 = -3\nx2 = -2"), //A1 B1 C1
            Arguments.of(-1.0, 0.0, 0.0, null),                 //A1 B2 C2
            Arguments.of(-1.0, 1.0, 6.0, "x1 = 3\nx2 = -2"),    //A1 B3 C3
            Arguments.of(0.0, -5.0, 0.0, null),                 //A2 B1 C2
            Arguments.of(0.0, 0.0, 6.0, null),                  //A2 B2 C3
            Arguments.of(0.0, 5.0, -6.0, null),                 //A2 B3 C1
            Arguments.of(1.0, -5.0, 6.0, "x1 = 3\nx2 = 2"),     //A3 B1 C3
            Arguments.of(1.0, 0.0, -4.0, "x1 = 2\nx2 = -2"),    //A3 B2 C1
            Arguments.of(1.0, 5.0, 0.0, null)                   //A3 B3 C2
        );
    }

    //3-wise, 27 cases: every combination of A, B and C (3 x 3 x 3)
    @Tag("3-wise")
    @ParameterizedTest(name = "[3-Wise #{index}] a={0}, b={1}, c={2}")
    @MethodSource("allCombinationCases")
    void allCombinations(double a, double b, double c, String expected)
    {
        checkSolve(a, b, c, expected);
    }

    static Stream<Arguments> allCombinationCases()
    {
        return Stream.of(
            //A1
            Arguments.of(-1.0, -5.0, -6.0, "x1 = -3\nx2 = -2"),
            Arguments.of(-1.0, -5.0, 0.0, null),
            Arguments.of(-1.0, -5.0, 6.0, "x1 = -6\nx2 = 1"),
            Arguments.of(-1.0, 0.0, -4.0, "x1 = -2i\nx2 = --2i"),
            Arguments.of(-1.0, 0.0, 0.0, null),
            Arguments.of(-1.0, 0.0, 4.0, "x1 = -2\nx2 = 2"),
            Arguments.of(-1.0, 5.0, -6.0, "x1 = 3\nx2 = 2"),
            Arguments.of(-1.0, 5.0, 0.0, null),
            Arguments.of(-1.0, 1.0, 6.0, "x1 = 3\nx2 = -2"),

            //A2, a = 0 so all of these throw
            Arguments.of(0.0, -5.0, -6.0, null),
            Arguments.of(0.0, -5.0, 0.0, null),
            Arguments.of(0.0, -5.0, 6.0, null),
            Arguments.of(0.0, 0.0, -6.0, null),
            Arguments.of(0.0, 0.0, 0.0, null),
            Arguments.of(0.0, 0.0, 6.0, null),
            Arguments.of(0.0, 5.0, -6.0, null),
            Arguments.of(0.0, 5.0, 0.0, null),
            Arguments.of(0.0, 5.0, 6.0, null),

            //A3
            Arguments.of(1.0, -1.0, -6.0, "x1 = 3\nx2 = -2"),
            Arguments.of(1.0, -5.0, 0.0, null),
            Arguments.of(1.0, -5.0, 6.0, "x1 = 3\nx2 = 2"),
            Arguments.of(1.0, 0.0, -4.0, "x1 = 2\nx2 = -2"),
            Arguments.of(1.0, 0.0, 0.0, null),
            Arguments.of(1.0, 0.0, 4.0, "x1 = 2i\nx2 = -2i"),
            Arguments.of(1.0, 1.0, -6.0, "x1 = -3\nx2 = 2"),
            Arguments.of(1.0, 5.0, 0.0, null),
            Arguments.of(1.0, 5.0, 6.0, "x1 = -3\nx2 = -2")
        );
    }

    //Higher order: A, B, C plus D (double roots, complex roots, decimals, overflow)
    @Tag("4-wise")
    @ParameterizedTest(name = "[4-Wise #{index}] a={0}, b={1}, c={2}")
    @MethodSource("higherOrderCases")
    void higherOrder(double a, double b, double c, String expected)
    {
        checkSolve(a, b, c, expected);
    }

    static Stream<Arguments> higherOrderCases()
    {
        return Stream.of(
            //discriminant = 0, only x1 is printed
            Arguments.of(1.0, 2.0, 1.0, "x1 = -1"),
            Arguments.of(-1.0, -4.0, -4.0, "x1 = -2"),
            //complex with imaginary part 1
            Arguments.of(1.0, -4.0, 5.0, "x1 = 2 + i\nx2 = 2 - i"),
            Arguments.of(1.0, 0.0, 1.0, "x1 = i\nx2 = -i"),
            //complex with |a| != 1, kills the 2*a -> 2/a mutants (lines 39 and 40)
            Arguments.of(2.0, -4.0, 4.0, "x1 = 1 + i\nx2 = 1 - i"),
            //complex with non-integer parts, covers formatDouble's decimal branch (line 105)
            Arguments.of(2.0, 2.0, 1.0, "x1 = -0.5 + 0.5i\nx2 = -0.5 - 0.5i"),
            //D2 decimals
            Arguments.of(0.5, -2.5, 3.0, "x1 = 3\nx2 = 2"),
            //real root that is not an integer (formatDouble line 105)
            Arguments.of(2.0, -5.0, 2.0, "x1 = 2\nx2 = 0.5"),
            //D3 b^2 swallows 4ac, then Infinity - Infinity = NaN
            Arguments.of(1.0, 1e10, 1.0, null),
            Arguments.of(Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE, null)
        );
    }
	@Tag("MainTest")
	@org.junit.jupiter.api.Test
	void testMainInteractiveLoop() {
		String simulatedInput = String.join("\n",
			"abc",                     // NumberFormatException
			"1e400",                   // NotEnoughPrecisionException in validateInput
			"0",                       // a == 0
			"1", "5", "6",             // valid equation
			"y",                       // loop again
			"1", "10000000000", "1",   // NotEnoughPrecisionException in solveQuadratic (b^2 swallows 4ac)
			"n"                        // exit
		) + "\n";

		java.io.InputStream originalIn = System.in;
		long start = System.nanoTime(); // run the timer
		try {
			System.setIn(new java.io.ByteArrayInputStream(simulatedInput.getBytes()));
			Quadratic.main(new String[0]);
			String console = output.toString();
			//one assertion per println in main, so removing any of them is detected
			assertTrue(console.contains("Welcome to Quadratic Equation Solver."));                  //line 142
			assertTrue(console.contains("Enter a value for 'a':"));                                 //line 154
			assertTrue(console.contains("Enter a value for 'b':"));                                 //line 161
			assertTrue(console.contains("Enter a value for 'c':"));                                 //line 163
			assertTrue(console.contains("The value you entered is too large or too small!"));       //line 166 ("1e400")
			assertTrue(console.contains("The value you entered is not allowed!"));                  //line 170 ("abc")
			assertTrue(console.contains("'a' cannot be zero!"));                                    //line 158
			assertTrue(console.contains("x1 = -3"));
			//only reached if "y" really loops again, kills the negated conditional on line 187
			assertTrue(console.contains("Failed to find an accurate solution!"));                   //line 178
			assertTrue(console.contains("Would you like to try again? [y/n]"));                     //line 183
			assertTrue(console.contains("Thank you for using Quadratic Equation Solver!"));
		} finally {
			totalNanos += System.nanoTime() - start; // stop the timer
			System.setIn(originalIn);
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
            //each case time, we use err to no pollutin the out used for checks
            System.err.printf("  (a=%.1f, b=%.1f, c=%.1f) -> %.3f ms%n", a, b, c, elapsed / 1_000_000.0);
        }
    }
}