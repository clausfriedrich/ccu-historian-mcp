package de.clausfriedrich.ccuhistorianmcp.analysis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;

import org.junit.jupiter.api.Test;

class TimeSpecTest {

	/** Monday after the change to summer time (Sunday 2026-03-29, 02:00 -> 03:00). */
	private static final Instant NOW = OffsetDateTime.parse("2026-03-30T10:00:00+02:00").toInstant();

	private static Instant at(String iso) {
		return OffsetDateTime.parse(iso).toInstant();
	}

	@Test
	void parsesIsoWithOffsetAndZ() {
		assertEquals(at("2026-03-28T22:00:00+01:00"), TimeSpec.parse("2026-03-28T22:00:00+01:00", NOW));
		assertEquals(at("2026-03-28T21:00:00Z"), TimeSpec.parse("2026-03-28T21:00:00Z", NOW));
	}

	@Test
	void timesWithoutOffsetAreLocal() {
		assertEquals(at("2026-03-28T22:00:00+01:00"), TimeSpec.parse("2026-03-28T22:00", NOW));
		assertEquals(at("2026-03-30T00:00:00+02:00"), TimeSpec.parse("2026-03-30", NOW));
	}

	@Test
	void keywords() {
		assertEquals(NOW, TimeSpec.parse("now", NOW));
		assertEquals(at("2026-03-30T00:00:00+02:00"), TimeSpec.parse("today", NOW));
		assertEquals(at("2026-03-29T00:00:00+01:00"), TimeSpec.parse("Yesterday", NOW));
	}

	@Test
	void relativeHoursAreExactDurations() {
		assertEquals(NOW.minus(Duration.ofHours(12)), TimeSpec.parse("-12h", NOW));
		assertEquals(NOW.minus(Duration.ofMinutes(30)), TimeSpec.parse("-30m", NOW));
	}

	@Test
	void relativeDaysAreCalendarDaysAcrossClockChange() {
		// one week back crosses the change to summer time: same local time, 167 real hours
		Instant weekAgo = TimeSpec.parse("-7d", NOW);
		assertEquals(at("2026-03-23T10:00:00+01:00"), weekAgo);
		assertEquals(Duration.ofHours(167), Duration.between(weekAgo, NOW));
		assertEquals(at("2026-03-16T10:00:00+01:00"), TimeSpec.parse("-2w", NOW));
	}

	@Test
	void offsetsFromADayUseLocalClockTime() {
		// the clock change day has only 23 hours, 18h after midnight would be 19:00
		assertEquals(at("2026-03-29T18:00:00+02:00"), TimeSpec.parse("yesterday+18h", NOW));
		assertEquals(at("2026-03-30T08:00:00+02:00"), TimeSpec.parse("today+8h", NOW));
		assertEquals(at("2026-03-23T00:00:00+01:00"), TimeSpec.parse("today-7d", NOW));
	}

	@Test
	void rejectsInvalidText() {
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> TimeSpec.parse("last tuesday", NOW));
		assertTrue(e.getMessage().contains("last tuesday"), e.getMessage());
		assertThrows(IllegalArgumentException.class, () -> TimeSpec.parse(" ", NOW));
	}

	@Test
	void rangeEndDefaultsToNowAndIsCappedAtNow() {
		TimeRange range = TimeSpec.parseRange("-1h", null, NOW);
		assertEquals(NOW, range.end());
		assertEquals(NOW, TimeSpec.parseRange("-1h", "2030-01-01", NOW).end());
	}

	@Test
	void rangeBeginMustBeBeforeEnd() {
		assertThrows(IllegalArgumentException.class, () -> TimeSpec.parseRange("today", "yesterday", NOW));
		assertThrows(IllegalArgumentException.class, () -> TimeSpec.parseRange("2030-01-01", null, NOW));
	}

	@Test
	void formatsWithLocalOffset() {
		assertEquals("2026-03-29T01:30:00+01:00", TimeSpec.format(at("2026-03-29T00:30:00Z")));
		assertEquals("2026-03-29T03:30:00+02:00", TimeSpec.format(at("2026-03-29T01:30:00Z")));
	}

}
