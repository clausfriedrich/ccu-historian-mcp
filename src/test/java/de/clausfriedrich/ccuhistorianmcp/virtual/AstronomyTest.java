package de.clausfriedrich.ccuhistorianmcp.virtual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import de.clausfriedrich.ccuhistorianmcp.analysis.TimeSpec;
import de.clausfriedrich.ccuhistorianmcp.virtual.Astronomy.Band;
import de.clausfriedrich.ccuhistorianmcp.virtual.Astronomy.Change;
import de.clausfriedrich.ccuhistorianmcp.virtual.VirtualConfig.Location;
import de.clausfriedrich.ccuhistorianmcp.virtual.VirtualConfig.SunAngle;

/**
 * Reference values: timeanddate.com for Berlin (52.52° N, 13.40° E), retrieved 2026-12-05,
 * rounded there to whole minutes. The library promises about one minute; we allow two.
 */
class AstronomyTest {

	private static final Astronomy BERLIN = new Astronomy(new Location(52.52, 13.40, 0));

	private static final Duration TOLERANCE = Duration.ofMinutes(2);

	private static Band sun(String angle) {
		SunAngle named = SunAngle.NAMED.stream().filter(a -> a.name().equals(angle)).findFirst().orElseThrow();
		return Band.of(Calculation.SUN_ABOVE, named);
	}

	private static Instant local(String dateTime) {
		return LocalDateTime.parse(dateTime).atZone(TimeSpec.ZONE).toInstant();
	}

	private static List<Change> day(Band band, String date) {
		LocalDate d = LocalDate.parse(date);
		return BERLIN.changes(band, d.atStartOfDay(TimeSpec.ZONE).toInstant(),
				d.plusDays(1).atStartOfDay(TimeSpec.ZONE).toInstant());
	}

	private static void assertChange(Change change, boolean on, String expectedLocal) {
		assertEquals(on, change.on(), change.toString());
		Duration diff = Duration.between(local(expectedLocal), change.time()).abs();
		assertTrue(diff.compareTo(TOLERANCE) <= 0,
				"expected " + expectedLocal + " but was " + TimeSpec.format(change.time()));
	}

	@Test
	void sunriseSunsetAndTwilightAtWinterSolstice() {
		List<Change> visual = day(sun("visual"), "2026-12-21");
		assertEquals(2, visual.size(), visual.toString());
		assertChange(visual.get(0), true, "2026-12-21T08:14");
		assertChange(visual.get(1), false, "2026-12-21T15:54");

		List<Change> civil = day(sun("civil"), "2026-12-21");
		assertChange(civil.get(0), true, "2026-12-21T07:33");
		assertChange(civil.get(1), false, "2026-12-21T16:35");

		List<Change> nautical = day(sun("nautical"), "2026-12-21");
		assertChange(nautical.get(0), true, "2026-12-21T06:48");
		assertChange(nautical.get(1), false, "2026-12-21T17:20");

		List<Change> astronomical = day(sun("astronomical"), "2026-12-21");
		assertChange(astronomical.get(0), true, "2026-12-21T06:07");
		assertChange(astronomical.get(1), false, "2026-12-21T18:01");
	}

	@Test
	void summerSolsticeHasNoAstronomicalNight() {
		List<Change> visual = day(sun("visual"), "2026-06-21");
		assertChange(visual.get(0), true, "2026-06-21T04:43");
		assertChange(visual.get(1), false, "2026-06-21T21:33");

		List<Change> civil = day(sun("civil"), "2026-06-21");
		assertChange(civil.get(0), true, "2026-06-21T03:53");
		assertChange(civil.get(1), false, "2026-06-21T22:23");

		// nautical: the evening twilight ends at 23:47, the morning one began at 02:29
		List<Change> nautical = day(sun("nautical"), "2026-06-21");
		assertChange(nautical.get(0), true, "2026-06-21T02:29");
		assertChange(nautical.get(1), false, "2026-06-21T23:47");

		// at 52.5° N the sun stays above -18° all night around the solstice
		assertTrue(day(sun("astronomical"), "2026-06-21").isEmpty());
		assertTrue(BERLIN.state(sun("astronomical"), local("2026-06-21T01:00")));
	}

	@Test
	void moonriseAndMoonset() {
		// 1 December: no moonrise, moonset 12:45; 2 December: moonrise 00:26, moonset 12:56
		Band moon = Band.of(Calculation.MOON_ABOVE, null);
		List<Change> first = day(moon, "2026-12-01");
		assertEquals(1, first.size(), first.toString());
		assertChange(first.get(0), false, "2026-12-01T12:45");

		List<Change> second = day(moon, "2026-12-02");
		assertEquals(2, second.size(), second.toString());
		assertChange(second.get(0), true, "2026-12-02T00:26");
		assertChange(second.get(1), false, "2026-12-02T12:56");
	}

	@Test
	void positionsAndIllumination() {
		// solar noon 21 December 12:04 at 14.1°
		Instant noon = local("2026-12-21T12:04");
		assertEquals(14.1, BERLIN.value(Calculation.SUN_ALTITUDE, noon), 0.3);
		assertEquals(180.0, BERLIN.value(Calculation.SUN_AZIMUTH, noon), 1.0);
		// sunrise 21 June at an azimuth of 48°
		assertEquals(48.0, BERLIN.value(Calculation.SUN_AZIMUTH, local("2026-06-21T04:43")), 1.5);
		// moonset 1 December at an azimuth of 279°
		assertEquals(279.0, BERLIN.value(Calculation.MOON_AZIMUTH, local("2026-12-01T12:45")), 1.5);
		assertEquals(0.0, BERLIN.value(Calculation.MOON_ALTITUDE, local("2026-12-01T12:45")), 1.0);
		// illumination on 1 December about 50 % (the reference gives no time of day; about 12 % per day)
		double illumination = BERLIN.value(Calculation.MOON_ILLUMINATION, local("2026-12-01T12:00"));
		assertTrue(illumination > 40 && illumination < 60, "illumination " + illumination);
	}

	@Test
	void statesAgreeWithTheSunAltitude() {
		// between two changes the state must match the altitude computed independently
		Instant begin = local("2026-03-01T00:00");
		Instant end = local("2026-03-15T00:00");
		for (String angle : List.of("civil", "nautical", "astronomical")) {
			Band band = sun(angle);
			double degrees = band.lower().sunAngle().degrees();
			List<Instant> bounds = new ArrayList<>();
			bounds.add(begin);
			BERLIN.changes(band, begin, end).forEach(c -> bounds.add(c.time()));
			bounds.add(end);
			assertEquals(2 * 14 + 2, bounds.size(), angle);
			for (int i = 0; i + 1 < bounds.size(); i++) {
				Instant middle = bounds.get(i).plus(Duration.between(bounds.get(i), bounds.get(i + 1)).dividedBy(2));
				boolean expected = BERLIN.value(Calculation.SUN_ALTITUDE, middle) > degrees;
				assertEquals(expected, BERLIN.state(band, middle), angle + " at " + TimeSpec.format(middle));
			}
		}
	}

	@Test
	void changesAlternateAndDoNotDependOnHowTheRangeIsSplit() {
		Band moon = Band.of(Calculation.MOON_ABOVE, null);
		Instant begin = local("2026-11-01T00:00");
		Instant middle = local("2026-11-08T13:17");
		Instant end = local("2026-11-29T00:00");
		for (Band band : List.of(sun("visual"), moon, Band.of(Calculation.GOLDEN_HOUR, null))) {
			List<Change> whole = BERLIN.changes(band, begin, end);
			List<Change> split = new ArrayList<>(BERLIN.changes(band, begin, middle));
			split.addAll(BERLIN.changes(band, middle, end));
			assertEquals(whole, split);
			boolean state = BERLIN.state(band, begin);
			for (Change change : whole) {
				assertEquals(!state, change.on(), change.toString());
				state = change.on();
			}
		}
	}

	@Test
	void goldenAndBlueHourLieAroundSunriseAndSunset() {
		List<Change> golden = day(Band.of(Calculation.GOLDEN_HOUR, null), "2026-12-21");
		List<Change> blue = day(Band.of(Calculation.BLUE_HOUR, null), "2026-12-21");
		List<Change> sunrise = day(sun("visual"), "2026-12-21");
		assertEquals(4, golden.size(), golden.toString());
		assertEquals(4, blue.size(), blue.toString());
		// morning: blue hour, then golden hour around sunrise; evening the other way round
		assertTrue(blue.get(1).time().equals(golden.get(0).time()), "blue hour ends where golden hour begins");
		assertTrue(golden.get(0).time().isBefore(sunrise.get(0).time()));
		assertTrue(golden.get(1).time().isAfter(sunrise.get(0).time()));
		assertTrue(golden.get(2).time().isBefore(sunrise.get(1).time()));
		assertTrue(golden.get(3).time().equals(blue.get(2).time()), "golden hour ends where blue hour begins");
		assertFalse(BERLIN.state(Band.of(Calculation.GOLDEN_HOUR, null), local("2026-12-21T12:00")));
	}

	@Test
	void gridIsAlignedToFiveMinutes() {
		List<Instant> grid = Astronomy.grid(local("2026-12-05T10:02:30"), local("2026-12-05T10:20"));
		assertEquals(List.of(local("2026-12-05T10:05"), local("2026-12-05T10:10"), local("2026-12-05T10:15")), grid);
	}

}
