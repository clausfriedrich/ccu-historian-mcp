package de.clausfriedrich.ccuhistorianmcp.analysis;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import de.clausfriedrich.ccuhistorianmcp.historian.Sample;

class CounterDeltaTest {

	/** Maximum of the energy counter of HM-ES-PMSw1-Pl (Wh). */
	private static final double MAX = 838859.1;

	private static final Instant T0 = Instant.parse("2026-12-04T00:00:00Z");

	private static Sample s(long minutes, double value) {
		return new Sample(T0.toEpochMilli() + minutes * 60_000, value, 2);
	}

	private static TimeRange range(long fromMinutes, long toMinutes) {
		return new TimeRange(T0.plus(Duration.ofMinutes(fromMinutes)), T0.plus(Duration.ofMinutes(toMinutes)));
	}

	private static CounterDelta run(List<TimeRange> intervals, Sample baseline, Sample... samples) {
		CounterDelta counter = new CounterDelta(intervals, baseline, MAX);
		for (Sample sample : samples) {
			counter.accept(sample);
		}
		return counter;
	}

	@Test
	void countsFromTheReadingBeforeTheRange() {
		CounterDelta c = run(List.of(range(0, 60)), s(-5, 1000), s(10, 1010), s(40, 1025.5));

		assertEquals(25.5, c.results().get(0).delta(), 1e-9);
	}

	@Test
	void withoutBaselineCountingStartsAtTheFirstValue() {
		CounterDelta c = run(List.of(range(0, 60)), null, s(10, 1010), s(40, 1025.5));

		assertEquals(15.5, c.results().get(0).delta(), 1e-9);
		assertEquals(1010.0, c.firstSample().number());
	}

	@Test
	void increaseCountsForTheIntervalOfTheLaterValue() {
		CounterDelta c = run(List.of(range(0, 60), range(60, 120)), s(-5, 100), s(50, 110), s(70, 130));

		assertEquals(10, c.results().get(0).delta(), 1e-9);
		assertEquals(20, c.results().get(1).delta(), 1e-9);
	}

	@Test
	void overflowAtTheMaximumIsDetected() {
		CounterDelta c = run(List.of(range(0, 60)), s(-5, 838000), s(10, 838800), s(20, 500));

		CounterDelta.Result r = c.results().get(0);
		assertEquals(800 + (MAX - 838800) + 500, r.delta(), 1e-6);
		assertEquals(1, r.overflows());
		assertEquals(0, r.resets());
	}

	@Test
	void resetToZeroIsDetected() {
		// power failure: the counter restarts at 0
		CounterDelta c = run(List.of(range(0, 60)), s(-5, 1000), s(10, 1020), s(20, 3), s(30, 10));

		CounterDelta.Result r = c.results().get(0);
		assertEquals(20 + 3 + 7, r.delta(), 1e-9);
		assertEquals(1, r.resets());
		assertEquals(0, r.overflows());
	}

	@Test
	void withoutKnownMaximumADropIsAReset() {
		CounterDelta counter = new CounterDelta(List.of(range(0, 60)), s(-5, 838800), null);
		counter.accept(s(10, 500));

		assertEquals(1, counter.results().get(0).resets());
		assertEquals(500, counter.results().get(0).delta(), 1e-9);
	}

	@Test
	void smallDropIsIgnoredAsGlitch() {
		CounterDelta c = run(List.of(range(0, 60)), s(-5, 1000), s(10, 999.5), s(20, 1001));

		CounterDelta.Result r = c.results().get(0);
		assertEquals(1, r.delta(), 1e-9);
		assertEquals(1, r.ignoredDrops());
	}

	@Test
	void intervalWithoutValuesHasNoConsumption() {
		CounterDelta c = run(List.of(range(0, 60), range(60, 120), range(120, 180)), s(-5, 100), s(30, 110),
				s(150, 130));

		assertEquals(0, c.results().get(1).delta(), 1e-9);
		assertEquals(0, c.results().get(1).values());
		assertEquals(20, c.results().get(2).delta(), 1e-9);
	}

}
