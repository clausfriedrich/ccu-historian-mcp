package de.clausfriedrich.ccuhistorianmcp.analysis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import de.clausfriedrich.ccuhistorianmcp.historian.Sample;

class StateDurationsTest {

	private static final Instant T0 = Instant.parse("2026-12-04T00:00:00Z");

	private static final long MIN = 60_000;

	private static Sample s(long minutes, double value) {
		return new Sample(T0.toEpochMilli() + minutes * MIN, value, 2);
	}

	private static TimeRange range(long fromMinutes, long toMinutes) {
		return new TimeRange(T0.plus(Duration.ofMinutes(fromMinutes)), T0.plus(Duration.ofMinutes(toMinutes)));
	}

	private static StateDurations.StateResult state(StateDurations.Result r, double value) {
		return r.states().stream().filter(s -> s.state() == value).findFirst().orElseThrow();
	}

	@Test
	void stateBeforeTheBeginCountsFromTheBegin() {
		// on since before the range, switched off after 30 minutes
		StateDurations d = new StateDurations(List.of(range(0, 60)), 1.0);
		d.accept(s(30, 0));

		StateDurations.Result r = d.results().get(0);
		assertEquals(30 * MIN, state(r, 1.0).durationMillis());
		assertEquals(30 * MIN, state(r, 0.0).durationMillis());
		assertEquals(1, state(r, 0.0).changes());
		assertEquals(0, state(r, 1.0).changes());
		assertEquals(0, r.unknownMillis());
	}

	@Test
	void withoutEarlierValueTheStartIsUnknown() {
		StateDurations d = new StateDurations(List.of(range(0, 60)), null);
		d.accept(s(15, 1));

		StateDurations.Result r = d.results().get(0);
		assertEquals(15 * MIN, r.unknownMillis());
		assertEquals(45 * MIN, state(r, 1.0).durationMillis());
		assertEquals(0, state(r, 1.0).changes(), "unknown -> known is no change");
	}

	@Test
	void durationsAreSplitAtIntervalBoundaries() {
		StateDurations d = new StateDurations(List.of(range(0, 60), range(60, 120)), 0.0);
		d.accept(s(30, 1));
		d.accept(s(90, 0));

		List<StateDurations.Result> results = d.results();
		assertEquals(30 * MIN, state(results.get(0), 1.0).durationMillis());
		assertEquals(30 * MIN, state(results.get(1), 1.0).durationMillis());
		assertEquals(1, state(results.get(0), 1.0).changes());
		assertEquals(1, state(results.get(1), 0.0).changes());
	}

	@Test
	void repeatedValueIsNoChange() {
		StateDurations d = new StateDurations(List.of(range(0, 60)), 1.0);
		d.accept(s(10, 1));
		d.accept(s(20, 1));

		StateDurations.Result r = d.results().get(0);
		assertEquals(60 * MIN, state(r, 1.0).durationMillis());
		assertEquals(0, state(r, 1.0).changes());
		assertEquals(2, r.values());
	}

	@Test
	void intervalWithoutValuesKeepsTheState() {
		StateDurations d = new StateDurations(List.of(range(0, 60), range(60, 120), range(120, 180)), 0.0);
		d.accept(s(30, 1));

		List<StateDurations.Result> results = d.results();
		assertEquals(60 * MIN, state(results.get(1), 1.0).durationMillis());
		assertEquals(0, results.get(1).values());
		assertEquals(60 * MIN, state(results.get(2), 1.0).durationMillis());
	}

	@Test
	void enumStatesAreCountedSeparately() {
		StateDurations d = new StateDurations(List.of(range(0, 60)), 0.0);
		d.accept(s(10, 2));
		d.accept(s(20, 1));
		d.accept(s(30, 2));

		StateDurations.Result r = d.results().get(0);
		assertEquals(List.of(0.0, 1.0, 2.0), r.states().stream().map(StateDurations.StateResult::state).toList());
		assertEquals(40 * MIN, state(r, 2.0).durationMillis());
		assertEquals(2, state(r, 2.0).changes());
	}

	@Test
	void dayWithClockChangeHas25HoursOfState() {
		TimeRange day = new TimeRange(OffsetDateTime.parse("2026-10-25T00:00:00+02:00").toInstant(),
				OffsetDateTime.parse("2026-10-26T00:00:00+01:00").toInstant());
		StateDurations d = new StateDurations(IntervalSpec.parse("1d").split(day, 10), 1.0);

		StateDurations.Result r = d.results().get(0);
		assertEquals(Duration.ofHours(25).toMillis(), state(r, 1.0).durationMillis());
		assertTrue(r.states().size() == 1);
	}

}
