package de.clausfriedrich.ccuhistorianmcp.analysis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

class IntervalSpecTest {

	private static Instant at(String iso) {
		return OffsetDateTime.parse(iso).toInstant();
	}

	private static TimeRange range(String begin, String end) {
		return new TimeRange(at(begin), at(end));
	}

	@Test
	void parsesUnits() {
		assertEquals(new IntervalSpec(15, IntervalSpec.Unit.MINUTE), IntervalSpec.parse("15m"));
		assertEquals(new IntervalSpec(1, IntervalSpec.Unit.HOUR), IntervalSpec.parse(" 1H "));
		assertEquals(new IntervalSpec(1, IntervalSpec.Unit.DAY), IntervalSpec.parse("1d"));
		assertEquals(new IntervalSpec(2, IntervalSpec.Unit.WEEK), IntervalSpec.parse("2w"));
		assertEquals(new IntervalSpec(1, IntervalSpec.Unit.MONTH), IntervalSpec.parse("1mo"));
		assertEquals("15m", IntervalSpec.parse("15min").toString());
	}

	@Test
	void rejectsInvalidIntervals() {
		assertThrows(IllegalArgumentException.class, () -> IntervalSpec.parse("0h"));
		assertThrows(IllegalArgumentException.class, () -> IntervalSpec.parse("1 year"));
		assertThrows(IllegalArgumentException.class, () -> IntervalSpec.parse(null));
	}

	@Test
	void dayHas25HoursWhenClockGoesBack() {
		// 2026-10-25: 03:00 summer time -> 02:00 winter time
		List<TimeRange> days = IntervalSpec.parse("1d")
			.split(range("2026-10-24T00:00:00+02:00", "2026-10-27T00:00:00+01:00"), 100);

		assertEquals(3, days.size());
		assertEquals(Duration.ofHours(24), days.get(0).duration());
		assertEquals(at("2026-10-25T00:00:00+02:00"), days.get(1).begin());
		assertEquals(at("2026-10-26T00:00:00+01:00"), days.get(1).end());
		assertEquals(Duration.ofHours(25), days.get(1).duration());
		assertEquals(Duration.ofHours(24), days.get(2).duration());
	}

	@Test
	void dayHas23HoursWhenClockGoesForward() {
		List<TimeRange> days = IntervalSpec.parse("1d")
			.split(range("2026-03-29T00:00:00+01:00", "2026-03-30T00:00:00+02:00"), 100);

		assertEquals(1, days.size());
		assertEquals(Duration.ofHours(23), days.get(0).duration());
	}

	@Test
	void hourIntervalsAcrossClockChange() {
		List<TimeRange> hours = IntervalSpec.parse("1h")
			.split(range("2026-10-25T00:00:00+02:00", "2026-10-26T00:00:00+01:00"), 100);

		assertEquals(25, hours.size());
		hours.forEach(h -> assertEquals(Duration.ofHours(1), h.duration()));
	}

	@Test
	void firstAndLastIntervalAreCutToTheRange() {
		List<TimeRange> parts = IntervalSpec.parse("15m")
			.split(range("2026-12-05T10:07:00+01:00", "2026-12-05T10:40:00+01:00"), 100);

		assertEquals(3, parts.size());
		assertEquals(at("2026-12-05T10:07:00+01:00"), parts.get(0).begin());
		assertEquals(at("2026-12-05T10:15:00+01:00"), parts.get(0).end());
		assertEquals(at("2026-12-05T10:30:00+01:00"), parts.get(2).begin());
		assertEquals(at("2026-12-05T10:40:00+01:00"), parts.get(2).end());
	}

	@Test
	void daysStartAtLocalMidnightEvenIfTheRangeDoesNot() {
		List<TimeRange> days = IntervalSpec.parse("1d")
			.split(range("2026-12-04T18:00:00+01:00", "2026-12-05T08:00:00+01:00"), 100);

		assertEquals(2, days.size());
		assertEquals(at("2026-12-05T00:00:00+01:00"), days.get(0).end());
	}

	@Test
	void weeksStartOnMondayAndMonthsOnTheFirst() {
		List<TimeRange> weeks = IntervalSpec.parse("1w")
			.split(range("2026-12-02T00:00:00+01:00", "2026-12-16T00:00:00+01:00"), 100);
		assertEquals(at("2026-12-07T00:00:00+01:00"), weeks.get(0).end()); // Monday

		List<TimeRange> months = IntervalSpec.parse("1mo")
			.split(range("2026-10-15T00:00:00+02:00", "2026-12-05T00:00:00+01:00"), 100);
		assertEquals(3, months.size());
		assertEquals(at("2026-11-01T00:00:00+01:00"), months.get(0).end());
	}

	@Test
	void tooManyIntervalsAreRejected() {
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> IntervalSpec.parse("1m")
			.split(range("2026-12-01T00:00:00+01:00", "2026-12-05T00:00:00+01:00"), 1000));
		assertEquals(true, e.getMessage().contains("more than 1000"), e.getMessage());
	}

}
