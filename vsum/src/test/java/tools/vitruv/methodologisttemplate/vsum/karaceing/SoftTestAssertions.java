package tools.vitruv.methodologisttemplate.vsum.karaceing;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.assertj.core.api.Assertions;
import org.assertj.core.api.SoftAssertions;
import org.assertj.core.api.StandardSoftAssertionsProvider;

/**
 * The assertions of the scenario postconditions, with the names of the JUnit assertions, implemented with AssertJ. Outside of
 * {@link #collect} they throw at the first violated check; inside, they are AssertJ soft assertions
 * ({@link org.assertj.core.api.SoftAssertions}): a violated check is recorded and the postcondition goes on, so all violated checks of
 * a postcondition are found. Example:
 * {@code List<Throwable> violated = SoftAssertions.collect(() -> test.assertScenario6Postconditions());}
 *
 * <p>An exception that is not an assertion (e.g. an element that is expected but missing) still ends the postcondition and is
 * recorded as its last violation; the checks after it were not evaluated.
 */
public final class SoftTestAssertions {

    /** The soft assertions of the {@link #collect} of the current thread; null outside of it. */
    private static final ThreadLocal<SoftAssertions> SOFT = new ThreadLocal<>();

    /** Only static methods. */
    private SoftTestAssertions() {
    }

    /**
     * Runs the check and returns every violated assertion (empty if it holds). Example:
     * {@code collect(test::assertScenario9Postconditions)}.
     *
     * @param check a postcondition that uses the assertions of this class
     */
    public static List<Throwable> collect(Runnable check) {
        SoftAssertions soft = new SoftAssertions();
        SOFT.set(soft);
        List<Throwable> aborted = new ArrayList<>();
        try {
            check.run();
        } catch (RuntimeException | AssertionError e) {
            aborted.add(e instanceof AssertionError ? e : new AssertionError("check aborted by " + e, e));
        } finally {
            SOFT.remove();
        }
        List<Throwable> violations = new ArrayList<>(soft.errorsCollected());
        violations.addAll(aborted);
        return violations;
    }

    /** Records the violation inside {@link #collect}, throws it otherwise. */
    public static void fail(String message) {
        SoftAssertions soft = SOFT.get();
        if (soft == null) {
            Assertions.fail(message);
        } else {
            soft.fail(message);
        }
    }

    /** The soft assertions inside {@link #collect}, the hard ones of AssertJ outside. */
    private static StandardSoftAssertionsProvider provider() {
        SoftAssertions soft = SOFT.get();
        return soft != null ? soft : HARD;
    }

    /** Throws at the first violation like {@link Assertions}: soft assertions that are checked after every assertion. */
    private static final SoftAssertions HARD = new org.assertj.core.api.SoftAssertions() {
        @Override
        public void onAssertionErrorCollected(AssertionError error) {
            throw error;
        }
    };

    public static void assertTrue(boolean condition) {
        provider().assertThat(condition).isTrue();
    }

    public static void assertTrue(boolean condition, String message) {
        provider().assertThat(condition).as(message).isTrue();
    }

    public static void assertTrue(boolean condition, Supplier<String> message) {
        provider().assertThat(condition).as(message).isTrue();
    }

    public static void assertFalse(boolean condition) {
        provider().assertThat(condition).isFalse();
    }

    public static void assertFalse(boolean condition, String message) {
        provider().assertThat(condition).as(message).isFalse();
    }

    public static void assertNull(Object actual) {
        provider().assertThat(actual).as("expected "+actual+" to not exist").isNull();
    }

    public static void assertNull(Object actual, String message) {
        provider().assertThat(actual).as(message).isNull();
    }

    public static void assertNotNull(Object actual) {
        provider().assertThat(actual).as("expected existence of object").isNotNull();
    }

    public static void assertNotNull(Object actual, String message) {
        provider().assertThat(actual).as(message).isNotNull();
    }

    public static void assertEquals(Object expected, Object actual) {
        provider().assertThat(actual).as("received " + actual + " instead of " + expected).isEqualTo(expected);
    }

    public static void assertEquals(Object expected, Object actual, String message) {
        provider().assertThat(actual).as(message).isEqualTo(expected);
    }

    /** Equal numbers with a tolerance. */
    public static void assertEquals(double expected, double actual, double delta) {
        provider().assertThat(actual).isEqualTo(expected, org.assertj.core.api.Assertions.within(delta));
    }

    public static void assertEquals(double expected, double actual, double delta, String message) {
        provider().assertThat(actual).as(message).isEqualTo(expected, org.assertj.core.api.Assertions.within(delta));
    }
}
