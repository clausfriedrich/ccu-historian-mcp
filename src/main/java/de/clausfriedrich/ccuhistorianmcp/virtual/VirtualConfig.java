package de.clausfriedrich.ccuhistorianmcp.virtual;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.exc.PropertyBindingException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Definitions of the virtual data points, read from a JSON file whose path is given in
 * {@value #ENV_FILE}. Without that variable there are no virtual data points.
 * <p>
 * Format:
 * <pre>
 * {
 *   "location": { "latitude": 51.0, "longitude": 9.0, "elevation": 200 },
 *   "virtualDataPoints": [
 *     { "id": -1, "name": "Sun above horizon", "category": "Astronomy", "calculation": "sunAbove", "angle": "visual" }
 *   ]
 * }
 * </pre>
 * The file is checked completely when the server starts; any error stops the start with a
 * message that names the file and the entry. Unknown fields are errors, so that typos do
 * not go unnoticed.
 *
 * @param location   place of the observer
 * @param dataPoints the virtual data points in file order
 */
public record VirtualConfig(Location location, List<Definition> dataPoints) {

	public static final String ENV_FILE = "VIRTUAL_DATAPOINTS_FILE";

	/**
	 * @param latitude  degrees north (negative: south), -90 to 90
	 * @param longitude degrees east (negative: west), -180 to 180
	 * @param elevation height above sea level in metres, 0 or more; only used for the visual sunrise and sunset
	 */
	public record Location(double latitude, double longitude, double elevation) {

		/** The coordinates are private data; they never appear in logs. */
		@Override
		public String toString() {
			return "Location[***]";
		}

	}

	/**
	 * One virtual data point.
	 *
	 * @param id          negative, unique
	 * @param name        display name
	 * @param category    shown as function ("Gewerk"), may be {@code null}
	 * @param room        may be {@code null}
	 * @param calculation what is computed
	 * @param sunAngle    threshold for {@link Calculation#SUN_ABOVE}, otherwise {@code null}
	 */
	public record Definition(long id, String name, String category, String room, Calculation calculation,
			SunAngle sunAngle) {
	}

	/**
	 * Threshold of {@link Calculation#SUN_ABOVE}.
	 *
	 * @param name    {@code visual}, {@code civil}, {@code nautical}, {@code astronomical} or the number
	 * @param degrees elevation angle of the sun's centre (for {@code visual} the nominal -0.833)
	 * @param visual  whether it is the visual sunrise/sunset: upper edge of the sun, with refraction
	 *                and the observer's elevation
	 */
	public record SunAngle(String name, double degrees, boolean visual) {

		static final List<SunAngle> NAMED = List.of(new SunAngle("visual", -0.833, true),
				new SunAngle("civil", -6.0, false), new SunAngle("nautical", -12.0, false),
				new SunAngle("astronomical", -18.0, false));

	}

	// --- reading ---

	/** Raw file content; boxed types so that missing fields can be detected. */
	record RawFile(RawLocation location, List<RawDataPoint> virtualDataPoints) {
	}

	record RawLocation(Double latitude, Double longitude, Double elevation) {
	}

	record RawDataPoint(Long id, String name, String category, String room, String calculation, JsonNode angle) {
	}

	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.build();

	/**
	 * Reads the file named in {@value #ENV_FILE}.
	 *
	 * @return empty if the variable is not set
	 * @throws IllegalArgumentException if the file cannot be read or is invalid
	 */
	public static Optional<VirtualConfig> fromEnvironment(Map<String, String> env) {
		String file = env.get(ENV_FILE);
		if (file == null || file.isBlank()) {
			return Optional.empty();
		}
		return Optional.of(load(Path.of(file.strip())));
	}

	/** @throws IllegalArgumentException if the file cannot be read or is invalid */
	public static VirtualConfig load(Path file) {
		String text;
		try {
			text = Files.readString(file, StandardCharsets.UTF_8);
		}
		catch (IOException e) {
			throw new IllegalArgumentException("Cannot read the virtual data points file " + file + " (" + ENV_FILE
					+ "): " + e.getClass().getSimpleName()
					+ (e.getMessage() == null ? "" : " (" + e.getMessage() + ")"), e);
		}
		return parse(text, file.toString());
	}

	/**
	 * @param source file name for error messages
	 * @throws IllegalArgumentException if the content is invalid
	 */
	public static VirtualConfig parse(String json, String source) {
		RawFile raw;
		try {
			raw = JSON.readValue(json, RawFile.class);
		}
		catch (PropertyBindingException e) {
			throw invalid(source, "unknown field '" + e.getPropertyName() + "' in line " + e.getLocation().getLineNr());
		}
		catch (JacksonException e) {
			throw invalid(source, "not valid JSON or wrong value type: " + e.getOriginalMessage()
					+ (e.getLocation() == null ? "" : " (line " + e.getLocation().getLineNr() + ")"));
		}
		if (raw == null) {
			throw invalid(source, "the file is empty.");
		}
		Location location = location(raw.location(), source);
		if (raw.virtualDataPoints() == null || raw.virtualDataPoints().isEmpty()) {
			throw invalid(source, "'virtualDataPoints' is missing or empty.");
		}
		List<Definition> definitions = new ArrayList<>();
		Set<Long> ids = new HashSet<>();
		for (int i = 0; i < raw.virtualDataPoints().size(); i++) {
			Definition definition = definition(raw.virtualDataPoints().get(i), i + 1, source);
			if (!ids.add(definition.id())) {
				throw invalid(source, "entry " + (i + 1) + ": the id " + definition.id() + " is used twice.");
			}
			definitions.add(definition);
		}
		return new VirtualConfig(location, List.copyOf(definitions));
	}

	private static Location location(RawLocation raw, String source) {
		if (raw == null) {
			throw invalid(source, "'location' with 'latitude' and 'longitude' is missing.");
		}
		if (raw.latitude() == null || raw.latitude() < -90 || raw.latitude() > 90) {
			throw invalid(source, "'location.latitude' must be a number from -90 to 90 (degrees north).");
		}
		if (raw.longitude() == null || raw.longitude() < -180 || raw.longitude() > 180) {
			throw invalid(source, "'location.longitude' must be a number from -180 to 180 (degrees east).");
		}
		double elevation = raw.elevation() == null ? 0.0 : raw.elevation();
		if (elevation < 0 || elevation > 9000) {
			throw invalid(source, "'location.elevation' must be the height above sea level in metres, 0 to 9000.");
		}
		return new Location(raw.latitude(), raw.longitude(), elevation);
	}

	private static Definition definition(RawDataPoint raw, int number, String source) {
		String entry = "entry " + number;
		if (raw == null) {
			throw invalid(source, entry + " is empty.");
		}
		if (raw.id() == null || raw.id() >= 0) {
			throw invalid(source, entry + ": 'id' must be a negative whole number (e.g. -1), so that it cannot "
					+ "clash with the Historian's IDs.");
		}
		entry = entry + " (id " + raw.id() + ")";
		if (raw.name() == null || raw.name().isBlank()) {
			throw invalid(source, entry + ": 'name' is missing.");
		}
		Calculation calculation = Calculation.byConfigName(raw.calculation());
		if (calculation == null) {
			throw invalid(source, entry + ": 'calculation' must be one of " + Calculation.configNames() + ", not '"
					+ raw.calculation() + "'.");
		}
		SunAngle sunAngle = null;
		if (calculation == Calculation.SUN_ABOVE) {
			sunAngle = sunAngle(raw.angle(), entry, source);
		}
		else if (raw.angle() != null && !raw.angle().isNull()) {
			throw invalid(source, entry + ": 'angle' is only allowed with 'sunAbove'.");
		}
		return new Definition(raw.id(), raw.name().strip(), blankToNull(raw.category()), blankToNull(raw.room()),
				calculation, sunAngle);
	}

	private static SunAngle sunAngle(JsonNode angle, String entry, String source) {
		String allowed = "'angle' must be 'visual', 'civil', 'nautical', 'astronomical' or a number of degrees "
				+ "from -90 to 90";
		if (angle == null || angle.isNull()) {
			throw invalid(source, entry + ": 'sunAbove' needs " + allowed + ".");
		}
		if (angle.isNumber()) {
			double degrees = angle.asDouble();
			if (degrees < -90 || degrees > 90) {
				throw invalid(source, entry + ": " + allowed + ".");
			}
			return new SunAngle(angle.asString(), degrees, false);
		}
		if (angle.isString()) {
			String name = angle.asString().strip().toLowerCase(Locale.ROOT);
			for (SunAngle named : SunAngle.NAMED) {
				if (named.name().equals(name)) {
					return named;
				}
			}
		}
		throw invalid(source, entry + ": " + allowed + ", not " + angle + ".");
	}

	private static String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value.strip();
	}

	private static IllegalArgumentException invalid(String source, String message) {
		return new IllegalArgumentException("Virtual data points file " + source + ": " + message);
	}

}
