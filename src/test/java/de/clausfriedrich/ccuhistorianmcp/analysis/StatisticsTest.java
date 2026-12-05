package de.clausfriedrich.ccuhistorianmcp.analysis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import de.clausfriedrich.ccuhistorianmcp.historian.Sample;

class StatisticsTest {

	private static final long T0 = Instant.parse("2026-12-04T23:00:00Z").toEpochMilli();

	private static Sample s(long seconds, double value) {
		return new Sample(T0 + seconds * 1000, value, 2);
	}

	private static TimeRange range(long fromSeconds, long toSeconds) {
		return new TimeRange(Instant.ofEpochMilli(T0 + fromSeconds * 1000), Instant.ofEpochMilli(T0 + toSeconds * 1000));
	}

	private static List<Statistics.Result> run(List<TimeRange> intervals, boolean continuous, Sample... samples) {
		Statistics statistics = new Statistics(intervals, continuous);
		for (Sample sample : samples) {
			statistics.accept(sample);
		}
		return statistics.results();
	}

	@Test
	void continuousMeanIsTimeWeightedLinear() {
		// 10 for 10 s rising to 20, then 20 for 20 s: arithmetic mean would be 16.67
		Statistics.Result r = run(List.of(range(0, 60)), true, s(0, 10), s(10, 20), s(30, 20)).get(0);

		assertEquals((15.0 * 10 + 20.0 * 20) / 30, r.mean(), 1e-9);
		assertEquals(3, r.count());
	}

	@Test
	void discreteMeanHoldsEachValueUntilTheNextAndTheLastUntilTheEnd() {
		// off 10 s, on 20 s, off 10 s up to the end of the interval -> on half of the time
		Statistics.Result r = run(List.of(range(0, 40)), false, s(0, 0), s(10, 1), s(30, 0)).get(0);

		assertEquals(0.5, r.mean(), 1e-9);
	}

	@Test
	void minMaxFirstLastWithTimes() {
		Statistics.Result r = run(List.of(range(0, 100)), true, s(5, 3.5), s(10, -2.0), s(20, 7.25), s(30, 1.0))
			.get(0);

		assertEquals(-2.0, r.min());
		assertEquals(T0 + 10_000, r.minTime());
		assertEquals(7.25, r.max());
		assertEquals(T0 + 20_000, r.maxTime());
		assertEquals(3.5, r.first());
		assertEquals(T0 + 5_000, r.firstTime());
		assertEquals(1.0, r.last());
		assertEquals(T0 + 30_000, r.lastTime());
	}

	@Test
	void maximumOfNegativeValuesIsNegative() {
		// the Historian's own maximum() starts at Double.MIN_VALUE and would return ~0 here
		Statistics.Result r = run(List.of(range(0, 100)), true, s(0, -5.0), s(10, -3.0)).get(0);

		assertEquals(-3.0, r.max());
	}

	@Test
	void emptyIntervalsHaveCountZeroAndNoInterpolation() {
		List<Statistics.Result> results = run(List.of(range(0, 10), range(10, 20), range(20, 30)), true, s(5, 1),
				s(25, 3));

		assertEquals(3, results.size());
		assertEquals(1, results.get(0).count());
		assertEquals(0, results.get(1).count());
		assertNull(results.get(1).mean());
		assertNull(results.get(1).min());
		assertEquals(1, results.get(2).count());
		assertEquals(3.0, results.get(2).mean());
	}

	@Test
	void valueOnABoundaryBelongsToTheLaterInterval() {
		List<Statistics.Result> results = run(List.of(range(0, 10), range(10, 20)), true, s(10, 4));

		assertEquals(0, results.get(0).count());
		assertEquals(1, results.get(1).count());
	}

	@Test
	void singleValueIsTheMean() {
		assertEquals(4.0, run(List.of(range(0, 10)), true, s(3, 4)).get(0).mean());
		assertEquals(4.0, run(List.of(range(0, 10)), false, s(3, 4)).get(0).mean());
	}

	@Test
	void valuesOutsideTheIntervalsAndTextAreIgnored() {
		Statistics statistics = new Statistics(List.of(range(10, 20)), true);
		statistics.accept(s(5, 100));
		statistics.accept(new Sample(T0 + 12_000, "text", 2));
		statistics.accept(s(15, 1));
		statistics.accept(s(25, 100));

		Statistics.Result r = statistics.results().get(0);
		assertEquals(1, r.count());
		assertEquals(1.0, r.max());
	}

}
