package de.clausfriedrich.ccuhistorianmcp.virtual;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint.Attributes;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint.DataPointId;
import de.clausfriedrich.ccuhistorianmcp.historian.Sample;
import de.clausfriedrich.ccuhistorianmcp.virtual.VirtualConfig.Definition;
import de.clausfriedrich.ccuhistorianmcp.virtual.VirtualConfig.SunAngle;

/**
 * One virtual data point: its {@link DataPoint} description and its computed values.
 * <p>
 * States are BOOL data points whose values are only the moments of change (1 = on, 0 = off),
 * like a switch in the archive. Measured values are FLOAT data points on the grid
 * {@link Astronomy#GRID}.
 */
public final class VirtualDataPoint {

	/** Address part of the ISE name of the astronomy data points. */
	static final String ADDRESS = "Astronomy";

	/** Historian status of computed values: quality "good". */
	static final int STATE_GOOD = 3;

	/** Look-back windows when searching for the last change before now. */
	private static final List<Duration> LOOK_BACK = List.of(Duration.ofDays(2), Duration.ofDays(8),
			Duration.ofDays(32), Duration.ofDays(128), Duration.ofDays(400));

	private final Definition definition;

	private final Astronomy astronomy;

	private final Astronomy.Band band;

	private final DataPoint dataPoint;

	VirtualDataPoint(Definition definition, Astronomy astronomy) {
		this.definition = definition;
		this.astronomy = astronomy;
		Calculation calculation = definition.calculation();
		this.band = calculation.isState() ? Astronomy.Band.of(calculation, definition.sunAngle()) : null;
		String parameter = calculation.parameter();
		if (definition.sunAngle() != null) {
			parameter = parameter + "_" + definition.sunAngle().name().toUpperCase(Locale.ROOT);
		}
		Attributes attributes = new Attributes(definition.name(), definition.room(), definition.category(),
				calculation.unit(), calculation.isState() ? "BOOL" : "FLOAT",
				calculation.minimum(), calculation.maximum(), comment(calculation, definition.sunAngle()));
		this.dataPoint = new DataPoint(definition.id(), new DataPointId(DataPoint.COMPUTED_INTERFACE, ADDRESS, parameter),
				!calculation.isState(), false, false, attributes);
	}

	public long id() {
		return definition.id();
	}

	public DataPoint dataPoint() {
		return dataPoint;
	}

	/** Values with {@code begin <= timestamp < end}: changes of a state, or grid values. */
	List<Sample> samples(Instant begin, Instant end) {
		List<Sample> samples = new ArrayList<>();
		if (band != null) {
			for (Astronomy.Change change : astronomy.changes(band, begin, end)) {
				samples.add(new Sample(change.time().toEpochMilli(), change.on() ? 1.0 : 0.0, STATE_GOOD));
			}
		}
		else {
			for (Instant time : Astronomy.grid(begin, end)) {
				samples.add(valueAt(time));
			}
		}
		return samples;
	}

	/** State or value at {@code at}, with {@code at} as timestamp. */
	Sample valueAt(Instant at) {
		double value = band != null ? (astronomy.state(band, at) ? 1.0 : 0.0)
				: astronomy.value(definition.calculation(), at);
		return new Sample(at.toEpochMilli(), value, STATE_GOOD);
	}

	/**
	 * Latest value at {@code now}: for a state the last change (so that the timestamp says
	 * since when it holds), for a measured value the value at {@code now}.
	 */
	Sample latest(Instant now) {
		if (band != null) {
			Instant end = now.plusMillis(1);
			for (Duration lookBack : LOOK_BACK) {
				List<Astronomy.Change> changes = astronomy.changes(band, now.minus(lookBack), end);
				if (!changes.isEmpty()) {
					Astronomy.Change last = changes.get(changes.size() - 1);
					return new Sample(last.time().toEpochMilli(), last.on() ? 1.0 : 0.0, STATE_GOOD);
				}
			}
		}
		return valueAt(now);
	}

	/** Explanation for Claude; the comment is also searched by search_datapoints. */
	static String comment(Calculation calculation, SunAngle sunAngle) {
		String text = switch (calculation) {
			case SUN_ABOVE -> sunAngle.visual()
					? "1 while the sun is above the horizon (upper edge, with refraction). "
							+ "The changes are sunrise (to 1) and sunset (to 0)."
					: "1 while the centre of the sun is above " + degrees(sunAngle.degrees()) + twilightName(sunAngle)
							+ ". The changes are the begin of dawn (to 1) and the end of dusk (to 0).";
			case GOLDEN_HOUR -> "1 while the sun is between " + degrees(Astronomy.BLUE_HOUR_UPPER) + " and "
					+ degrees(Astronomy.GOLDEN_HOUR_UPPER) + " (golden hour, morning and evening).";
			case BLUE_HOUR -> "1 while the sun is between " + degrees(Astronomy.BLUE_HOUR_LOWER) + " and "
					+ degrees(Astronomy.BLUE_HOUR_UPPER) + " (blue hour, morning and evening).";
			case MOON_ABOVE -> "1 while the moon is above the horizon (upper edge, with refraction). "
					+ "The changes are moonrise (to 1) and moonset (to 0); some days have no moonrise or no moonset.";
			case SUN_ALTITUDE -> "Altitude of the sun's centre in degrees, with refraction; negative = below the horizon.";
			case SUN_AZIMUTH -> "Direction of the sun in degrees: 0 north, 90 east, 180 south, 270 west. "
					+ "A mean across north (360 to 0) is not meaningful.";
			case MOON_ALTITUDE -> "Altitude of the moon's centre in degrees, with refraction; negative = below the horizon.";
			case MOON_AZIMUTH -> "Direction of the moon in degrees: 0 north, 90 east, 180 south, 270 west. "
					+ "A mean across north (360 to 0) is not meaningful.";
			case MOON_ILLUMINATION -> "Illuminated fraction of the moon in percent: 0 new moon, 100 full moon.";
		};
		String grid = calculation.isState() ? "" : " One value every " + Astronomy.GRID.toMinutes() + " minutes.";
		return "Computed by the server from the location, also for future times." + grid + " " + text
				+ " Accuracy about one minute.";
	}

	private static String twilightName(SunAngle angle) {
		return switch (angle.name()) {
			case "civil", "nautical", "astronomical" -> " (" + angle.name() + " twilight)";
			default -> "";
		};
	}

	private static String degrees(double value) {
		return (value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value)) + "°";
	}

}
