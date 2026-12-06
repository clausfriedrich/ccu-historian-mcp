package de.clausfriedrich.ccuhistorianmcp.virtual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.clausfriedrich.ccuhistorianmcp.virtual.VirtualConfig.Definition;

class VirtualConfigTest {

	private static final String LOCATION = """
			"location": { "latitude": 51.5, "longitude": 9.25, "elevation": 180 }""";

	private static VirtualConfig parse(String dataPoints) {
		return VirtualConfig.parse("{ " + LOCATION + ", \"virtualDataPoints\": [" + dataPoints + "] }", "test.json");
	}

	private static String error(String json) {
		return assertThrows(IllegalArgumentException.class, () -> VirtualConfig.parse(json, "test.json")).getMessage();
	}

	private static String errorFor(String dataPoints) {
		return error("{ " + LOCATION + ", \"virtualDataPoints\": [" + dataPoints + "] }");
	}

	@Test
	void validFile() {
		VirtualConfig config = parse("""
				{ "id": -1, "name": "Sonne über Horizont", "category": "Astronomie", "calculation": "sunAbove", "angle": "visual" },
				{ "id": -2, "name": "Bürgerliche Dämmerung", "category": "Astronomie", "room": "Garten",
				  "calculation": "sunAbove", "angle": "Civil" },
				{ "id": -3, "name": "Sonne über 10 Grad", "calculation": "sunAbove", "angle": 10 },
				{ "id": -4, "name": "Mond beleuchtet", "category": " ", "calculation": "moonIllumination" }
				""");

		assertEquals(51.5, config.location().latitude());
		assertEquals(9.25, config.location().longitude());
		assertEquals(180.0, config.location().elevation());
		assertEquals(4, config.dataPoints().size());
		Definition visual = config.dataPoints().get(0);
		assertEquals(-1, visual.id());
		assertEquals("Sonne über Horizont", visual.name());
		assertEquals("Astronomie", visual.category());
		assertEquals(Calculation.SUN_ABOVE, visual.calculation());
		assertTrue(visual.sunAngle().visual());
		assertEquals(-6.0, config.dataPoints().get(1).sunAngle().degrees());
		assertEquals("Garten", config.dataPoints().get(1).room());
		assertEquals(10.0, config.dataPoints().get(2).sunAngle().degrees());
		assertFalse(config.dataPoints().get(2).sunAngle().visual());
		assertNull(config.dataPoints().get(3).category());
		assertNull(config.dataPoints().get(3).sunAngle());
	}

	@Test
	void exampleFileInTheRepositoryIsValid() {
		VirtualConfig config = VirtualConfig.load(Path.of("examples", "virtual-datapoints.example.json"));

		assertEquals(Calculation.values().length + 3, config.dataPoints().size(), "every calculation, sunAbove 4 times");
	}

	@Test
	void elevationIsOptional() {
		VirtualConfig config = VirtualConfig.parse("""
				{ "location": { "latitude": 51.5, "longitude": 9.25 },
				  "virtualDataPoints": [ { "id": -1, "name": "Mond", "calculation": "moonAbove" } ] }""", "test.json");

		assertEquals(0.0, config.location().elevation());
	}

	@Test
	void coordinatesAreNotShownByToString() {
		VirtualConfig config = parse("{ \"id\": -1, \"name\": \"Mond\", \"calculation\": \"moonAbove\" }");

		assertFalse(config.toString().contains("51.5"), config.toString());
	}

	@Test
	void invalidEntriesAreReportedWithFileAndEntry() {
		assertTrue(errorFor("{ \"id\": 5, \"name\": \"A\", \"calculation\": \"moonAbove\" }")
			.startsWith("Virtual data points file test.json: entry 1: 'id' must be a negative"));
		assertTrue(errorFor("{ \"name\": \"A\", \"calculation\": \"moonAbove\" }").contains("'id' must be a negative"));
		assertTrue(errorFor("{ \"id\": -1, \"calculation\": \"moonAbove\" }").contains("entry 1 (id -1): 'name' is missing"));
		assertTrue(errorFor("{ \"id\": -1, \"name\": \"A\", \"calculation\": \"sunrise\" }")
			.contains("'calculation' must be one of 'sunAbove', 'goldenHour'"));
		assertTrue(errorFor("{ \"id\": -1, \"name\": \"A\", \"calculation\": \"sunAbove\" }")
			.contains("'sunAbove' needs 'angle'"));
		assertTrue(errorFor("{ \"id\": -1, \"name\": \"A\", \"calculation\": \"sunAbove\", \"angle\": \"golden\" }")
			.contains("'angle' must be 'visual'"));
		assertTrue(errorFor("{ \"id\": -1, \"name\": \"A\", \"calculation\": \"sunAbove\", \"angle\": 95 }")
			.contains("'angle' must be 'visual'"));
		assertTrue(errorFor("{ \"id\": -1, \"name\": \"A\", \"calculation\": \"moonAbove\", \"angle\": \"civil\" }")
			.contains("'angle' is only allowed with 'sunAbove'"));
		assertTrue(errorFor("""
				{ "id": -1, "name": "A", "calculation": "moonAbove" },
				{ "id": -1, "name": "B", "calculation": "sunAltitude" }""")
			.contains("entry 2: the id -1 is used twice"));
	}

	@Test
	void unknownFieldsAreErrors() {
		assertTrue(errorFor("{ \"id\": -1, \"name\": \"A\", \"calcultion\": \"moonAbove\" }")
			.contains("unknown field 'calcultion' in line 1"), errorFor("{ \"id\": -1, \"name\": \"A\", \"calcultion\": \"moonAbove\" }"));
	}

	@Test
	void invalidLocation() {
		assertTrue(error("{ \"virtualDataPoints\": [] }").contains("'location' with 'latitude' and 'longitude' is missing"));
		assertTrue(error("{ \"location\": { \"latitude\": 91, \"longitude\": 9 }, \"virtualDataPoints\": [] }")
			.contains("'location.latitude' must be a number from -90 to 90"));
		assertTrue(error("{ \"location\": { \"latitude\": 51 }, \"virtualDataPoints\": [] }")
			.contains("'location.longitude' must be a number from -180 to 180"));
		assertTrue(error("{ \"location\": { \"latitude\": 51, \"longitude\": 9, \"elevation\": -5 }, \"virtualDataPoints\": [] }")
			.contains("'location.elevation'"));
		assertTrue(error("{ " + LOCATION + ", \"virtualDataPoints\": [] }").contains("'virtualDataPoints' is missing or empty"));
	}

	@Test
	void invalidJson() {
		assertTrue(error("{ \"location\": ").contains("not valid JSON"));
		assertTrue(error("").contains("Virtual data points file test.json"));
	}

	@Test
	void environment(@TempDir Path dir) throws Exception {
		assertTrue(VirtualConfig.fromEnvironment(Map.of()).isEmpty());
		assertTrue(VirtualConfig.fromEnvironment(Map.of(VirtualConfig.ENV_FILE, " ")).isEmpty());

		Path file = dir.resolve("virtual.json");
		java.nio.file.Files.writeString(file, "{ " + LOCATION
				+ ", \"virtualDataPoints\": [ { \"id\": -1, \"name\": \"Mond über Horizont\", \"calculation\": \"moonAbove\" } ] }");
		assertEquals("Mond über Horizont",
				VirtualConfig.fromEnvironment(Map.of(VirtualConfig.ENV_FILE, file.toString())).orElseThrow()
					.dataPoints().get(0).name());

		String missing = assertThrows(IllegalArgumentException.class,
				() -> VirtualConfig.fromEnvironment(Map.of(VirtualConfig.ENV_FILE, dir.resolve("missing.json").toString())))
			.getMessage();
		assertTrue(missing.startsWith("Cannot read the virtual data points file"), missing);
	}

}
