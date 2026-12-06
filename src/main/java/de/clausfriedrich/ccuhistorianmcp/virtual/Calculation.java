package de.clausfriedrich.ccuhistorianmcp.virtual;

import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * What a virtual data point computes. State calculations ({@link #isState()}) are BOOL data
 * points whose values are only the moments of change; the others are measured values on a
 * fixed grid (see {@link Astronomy#GRID}).
 */
public enum Calculation {

	/** Sun above an angle (visual sunrise/sunset or a twilight). */
	SUN_ABOVE("sunAbove", "SUN_ABOVE", null, 0, 1),

	/** Sun between -4° and +6° (golden hour, as defined by commons-suncalc). */
	GOLDEN_HOUR("goldenHour", "GOLDEN_HOUR", null, 0, 1),

	/** Sun between -8° and -4° (blue hour, as defined by commons-suncalc). */
	BLUE_HOUR("blueHour", "BLUE_HOUR", null, 0, 1),

	/** Moon above the horizon (upper edge, with refraction). */
	MOON_ABOVE("moonAbove", "MOON_ABOVE", null, 0, 1),

	/** Visible altitude of the sun's centre in degrees, with refraction. */
	SUN_ALTITUDE("sunAltitude", "SUN_ALTITUDE", "°", -90, 90),

	/** Direction of the sun in degrees, north = 0, east = 90. */
	SUN_AZIMUTH("sunAzimuth", "SUN_AZIMUTH", "°", 0, 360),

	/** Visible altitude of the moon's centre in degrees, with refraction. */
	MOON_ALTITUDE("moonAltitude", "MOON_ALTITUDE", "°", -90, 90),

	/** Direction of the moon in degrees, north = 0, east = 90. */
	MOON_AZIMUTH("moonAzimuth", "MOON_AZIMUTH", "°", 0, 360),

	/** Illuminated fraction of the moon in percent (0 = new moon, 100 = full moon). */
	MOON_ILLUMINATION("moonIllumination", "MOON_ILLUMINATION", "%", 0, 100);

	private final String configName;

	private final String parameter;

	private final String unit;

	private final double minimum;

	private final double maximum;

	Calculation(String configName, String parameter, String unit, double minimum, double maximum) {
		this.configName = configName;
		this.parameter = parameter;
		this.unit = unit;
		this.minimum = minimum;
		this.maximum = maximum;
	}

	/** Name in the configuration file, e.g. {@code sunAbove}. */
	public String configName() {
		return configName;
	}

	/** Parameter part of the ISE name, e.g. {@code SUN_ALTITUDE}. */
	public String parameter() {
		return parameter;
	}

	/** Unit, {@code null} for states. */
	public String unit() {
		return unit;
	}

	public double minimum() {
		return minimum;
	}

	public double maximum() {
		return maximum;
	}

	/** Whether this is an on/off state (BOOL) rather than a measured value. */
	public boolean isState() {
		return unit == null;
	}

	/** @return the calculation or {@code null} if the name is unknown */
	static Calculation byConfigName(String name) {
		if (name == null) {
			return null;
		}
		String n = name.strip();
		for (Calculation c : values()) {
			if (c.configName.equals(n)) {
				return c;
			}
		}
		return null;
	}

	static String configNames() {
		return Arrays.stream(values()).map(c -> "'" + c.configName + "'").collect(Collectors.joining(", "));
	}

}
