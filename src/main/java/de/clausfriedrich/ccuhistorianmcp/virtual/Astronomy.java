package de.clausfriedrich.ccuhistorianmcp.virtual;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.shredzone.commons.suncalc.MoonIllumination;
import org.shredzone.commons.suncalc.MoonPosition;
import org.shredzone.commons.suncalc.MoonTimes;
import org.shredzone.commons.suncalc.SunPosition;
import org.shredzone.commons.suncalc.SunTimes;

import de.clausfriedrich.ccuhistorianmcp.virtual.VirtualConfig.Location;
import de.clausfriedrich.ccuhistorianmcp.virtual.VirtualConfig.SunAngle;

/**
 * Sun and moon calculations for one location, based on commons-suncalc (accuracy about one
 * minute according to its documentation).
 * <p>
 * States (sun above an angle, moon above the horizon, golden/blue hour) are described by
 * their moments of change. They are found with {@link SunTimes}/{@link MoonTimes} per UTC day,
 * one search after the other: each search reports whether the body is up at its start and the
 * first rise and set after it; the next change is the set if it is up, otherwise the rise.
 * Measured values (altitude, azimuth, illumination) are computed for a single moment.
 */
public final class Astronomy {

	/** Spacing of measured values (altitude, azimuth, illumination), aligned to full 5 minutes. */
	public static final Duration GRID = Duration.ofMinutes(5);

	/** Changes are computed per block of this length, aligned to UTC midnight. */
	static final Duration BLOCK = Duration.ofDays(1);

	/** Length of one search window for rises and sets; longer than a block. */
	static final Duration WINDOW = Duration.ofDays(2);

	/** After a change, the next search starts this much later, so that it does not find the same change again. */
	private static final Duration SKIP = Duration.ofMinutes(1);

	/** Angles that delimit the golden and blue hour, as defined by commons-suncalc. */
	static final double GOLDEN_HOUR_UPPER = SunTimes.Twilight.GOLDEN_HOUR.getAngle();

	static final double BLUE_HOUR_UPPER = SunTimes.Twilight.BLUE_HOUR.getAngle();

	static final double BLUE_HOUR_LOWER = SunTimes.Twilight.NIGHT_HOUR.getAngle();

	/** Sun above an angle, or the moon above the horizon ({@code sunAngle == null}). */
	record Threshold(SunAngle sunAngle) {

		static Threshold sun(SunAngle angle) {
			return new Threshold(angle);
		}

		static Threshold sun(double degrees) {
			return new Threshold(new SunAngle(String.valueOf(degrees), degrees, false));
		}

		static Threshold moon() {
			return new Threshold(null);
		}

	}

	/**
	 * A state that is on while the body is above {@code lower} and, if {@code upper} is set,
	 * not above {@code upper}.
	 */
	record Band(Threshold lower, Threshold upper) {

		static Band of(Calculation calculation, SunAngle sunAngle) {
			return switch (calculation) {
				case SUN_ABOVE -> new Band(Threshold.sun(sunAngle), null);
				case GOLDEN_HOUR -> new Band(Threshold.sun(BLUE_HOUR_UPPER), Threshold.sun(GOLDEN_HOUR_UPPER));
				case BLUE_HOUR -> new Band(Threshold.sun(BLUE_HOUR_LOWER), Threshold.sun(BLUE_HOUR_UPPER));
				case MOON_ABOVE -> new Band(Threshold.moon(), null);
				default -> throw new IllegalArgumentException(calculation + " is not a state");
			};
		}

	}

	/** A moment at which a state changes; {@code on} is the new state. */
	record Change(Instant time, boolean on) {
	}

	/** Result of one search window: state at its start and the first change in it ({@code null} if none). */
	private record Search(boolean up, Instant next) {
	}

	private final Location location;

	public Astronomy(Location location) {
		this.location = location;
	}

	// --- states ---

	/** Whether the state is on at {@code at}; a change exactly at {@code at} has already happened. */
	boolean state(Band band, Instant at) {
		boolean lower = stateAt(band.lower(), at, true);
		if (band.upper() == null) {
			return lower;
		}
		return lower && !stateAt(band.upper(), at, true);
	}

	/** Changes of the state with {@code begin <= time < end}, in time order. */
	List<Change> changes(Band band, Instant begin, Instant end) {
		if (band.upper() == null) {
			return changes(band.lower(), begin, end);
		}
		List<Change> lower = changes(band.lower(), begin, end);
		List<Change> upper = changes(band.upper(), begin, end);
		record Edge(Instant time, boolean upper, boolean on) {
		}
		List<Edge> edges = new ArrayList<>();
		lower.forEach(c -> edges.add(new Edge(c.time(), false, c.on())));
		upper.forEach(c -> edges.add(new Edge(c.time(), true, c.on())));
		edges.sort(Comparator.comparing(Edge::time));

		boolean lowerUp = stateAt(band.lower(), begin, false);
		boolean upperUp = stateAt(band.upper(), begin, false);
		boolean state = lowerUp && !upperUp;
		List<Change> result = new ArrayList<>();
		for (Edge edge : edges) {
			if (edge.upper()) {
				upperUp = edge.on();
			}
			else {
				lowerUp = edge.on();
			}
			boolean next = lowerUp && !upperUp;
			if (next != state) {
				result.add(new Change(edge.time(), next));
				state = next;
			}
		}
		return result;
	}

	/**
	 * Changes of one threshold with {@code begin <= time < end}, in time order, alternating.
	 * <p>
	 * The library interpolates between hourly positions counted from the start of each search,
	 * so a change found from a different start differs by a few seconds. To get the same
	 * result however a range is split (the tools read in pieces of 7 days), the changes are
	 * always computed for whole UTC days ({@link #BLOCK}) and then cut to the range.
	 */
	private List<Change> changes(Threshold threshold, Instant begin, Instant end) {
		List<Change> result = new ArrayList<>();
		boolean state = stateAt(threshold, begin, false);
		for (Instant start = blockStart(begin); start.isBefore(end); start = start.plus(BLOCK)) {
			for (Change change : block(threshold, start).changes()) {
				// a change found again from the next block's start does not change the state
				if (!change.time().isBefore(begin) && change.time().isBefore(end) && change.on() != state) {
					result.add(change);
					state = change.on();
				}
			}
		}
		return result;
	}

	/**
	 * State at {@code at}, taken from the block that contains it, so that it agrees with
	 * {@link #changes}.
	 *
	 * @param inclusive whether a change exactly at {@code at} counts
	 */
	private boolean stateAt(Threshold threshold, Instant at, boolean inclusive) {
		Block block = block(threshold, blockStart(at));
		boolean state = block.upAtStart();
		for (Change change : block.changes()) {
			if (change.time().isBefore(at) || (inclusive && change.time().equals(at))) {
				state = change.on();
			}
		}
		return state;
	}

	private static Instant blockStart(Instant at) {
		long blockMillis = BLOCK.toMillis();
		return Instant.ofEpochMilli(Math.floorDiv(at.toEpochMilli(), blockMillis) * blockMillis);
	}

	/** State at the start of a block and the changes in it. */
	private record Block(boolean upAtStart, List<Change> changes) {
	}

	/** Changes in {@code [start, start + BLOCK)}; depends only on {@code start}. */
	private Block block(Threshold threshold, Instant start) {
		Instant end = start.plus(BLOCK);
		List<Change> changes = new ArrayList<>();
		Search search = search(threshold, start, WINDOW);
		boolean upAtStart = search.up();
		while (search.next() != null && search.next().isBefore(end)) {
			changes.add(new Change(search.next(), !search.up()));
			search = search(threshold, search.next().plus(SKIP), WINDOW);
		}
		return new Block(upAtStart, changes);
	}

	/**
	 * Runs one search window of commons-suncalc. The library reports "always up" or "always
	 * down" from the state at the start of the window and clears that flag when it finds the
	 * matching change, so the state at the start is: always up, or (not always down and) the
	 * set comes before the rise.
	 */
	private Search search(Threshold threshold, Instant from, Duration limit) {
		ZonedDateTime start = ZonedDateTime.ofInstant(from, ZoneOffset.UTC);
		ZonedDateTime rise;
		ZonedDateTime set;
		boolean alwaysUp;
		boolean alwaysDown;
		if (threshold.sunAngle() == null) {
			MoonTimes times = MoonTimes.compute()
				.on(start)
				.at(location.latitude(), location.longitude())
				.elevation(location.elevation())
				.limit(limit)
				.execute();
			rise = times.getRise();
			set = times.getSet();
			alwaysUp = times.isAlwaysUp();
			alwaysDown = times.isAlwaysDown();
		}
		else {
			SunTimes.Parameters parameters = SunTimes.compute()
				.on(start)
				.at(location.latitude(), location.longitude())
				.elevation(location.elevation())
				.limit(limit);
			SunAngle angle = threshold.sunAngle();
			if (angle.visual()) {
				parameters.twilight(SunTimes.Twilight.VISUAL);
			}
			else {
				parameters.twilight(angle.degrees());
			}
			SunTimes times = parameters.execute();
			rise = times.getRise();
			set = times.getSet();
			alwaysUp = times.isAlwaysUp();
			alwaysDown = times.isAlwaysDown();
		}
		boolean up = alwaysUp || (!alwaysDown && set != null && (rise == null || set.isBefore(rise)));
		ZonedDateTime next = up ? set : rise;
		return new Search(up, next == null ? null : next.toInstant());
	}

	// --- measured values ---

	/** Value of a measured calculation at {@code at}, rounded to 2 decimal places. */
	double value(Calculation calculation, Instant at) {
		ZonedDateTime time = ZonedDateTime.ofInstant(at, ZoneOffset.UTC);
		double lat = location.latitude();
		double lng = location.longitude();
		double h = location.elevation();
		double value = switch (calculation) {
			case SUN_ALTITUDE -> SunPosition.compute().on(time).at(lat, lng).elevation(h).execute().getAltitude();
			case SUN_AZIMUTH -> SunPosition.compute().on(time).at(lat, lng).elevation(h).execute().getAzimuth();
			case MOON_ALTITUDE -> MoonPosition.compute().on(time).at(lat, lng).elevation(h).execute().getAltitude();
			case MOON_AZIMUTH -> MoonPosition.compute().on(time).at(lat, lng).elevation(h).execute().getAzimuth();
			case MOON_ILLUMINATION ->
				MoonIllumination.compute().on(time).at(lat, lng).elevation(h).execute().getFraction() * 100.0;
			default -> throw new IllegalArgumentException(calculation + " is not a measured value");
		};
		return Math.round(value * 100.0) / 100.0;
	}

	/** Grid times ({@link #GRID}) with {@code begin <= time < end}. */
	static List<Instant> grid(Instant begin, Instant end) {
		long step = GRID.toMillis();
		long first = Math.ceilDiv(begin.toEpochMilli(), step) * step;
		List<Instant> times = new ArrayList<>();
		for (long t = first; t < end.toEpochMilli(); t += step) {
			times.add(Instant.ofEpochMilli(t));
		}
		return times;
	}

}
