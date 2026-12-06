package de.clausfriedrich.ccuhistorianmcp.tools;

import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.isError;
import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.request;
import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import de.clausfriedrich.ccuhistorianmcp.analysis.TimeSpec;
import de.clausfriedrich.ccuhistorianmcp.historian.HistorianReader;
import de.clausfriedrich.ccuhistorianmcp.virtual.VirtualConfig;
import de.clausfriedrich.ccuhistorianmcp.virtual.VirtualHistorian;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The tools with virtual astronomy data points (Berlin) next to archived ones. Now is
 * 2026-12-05 12:00 ({@link TestData#NOW}).
 */
class VirtualDataPointsToolTest {

	private static final String CONFIG = """
			{
			  "location": { "latitude": 52.52, "longitude": 13.40 },
			  "virtualDataPoints": [
			    { "id": -1, "name": "Sonne über Horizont", "category": "Astronomie", "calculation": "sunAbove", "angle": "visual" },
			    { "id": -2, "name": "Sonnenhöhe", "category": "Astronomie", "calculation": "sunAltitude" }
			  ]
			}""";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static HistorianReader historian() {
		return new VirtualHistorian(TestData.historian(), VirtualConfig.parse(CONFIG, "test.json"), TestData.CLOCK);
	}

	/** {@code timestamp} (ISO with offset) lies between two local times. */
	private static void assertBetween(String timestamp, String fromLocal, String toLocal) {
		java.time.Instant t = java.time.OffsetDateTime.parse(timestamp).toInstant();
		java.time.Instant from = java.time.LocalDateTime.parse(fromLocal).atZone(TimeSpec.ZONE).toInstant();
		java.time.Instant to = java.time.LocalDateTime.parse(toLocal).atZone(TimeSpec.ZONE).toInstant();
		assertTrue(!t.isBefore(from) && t.isBefore(to), timestamp + " not between " + fromLocal + " and " + toLocal);
	}

	private static JsonNode json(CallToolResult result) {
		assertFalse(isError(result), text(result));
		return JSON.readTree(text(result));
	}

	@Test
	void sunriseAndSunsetTomorrow() {
		CallToolResult result = new GetTimeSeriesTool(historian(), TestData.MAPPER, TestData.CLOCK)
			.call(request(GetTimeSeriesTool.NAME, Map.of("id", -1, "begin", "tomorrow", "end", "tomorrow+1d")));

		JsonNode json = json(result);
		assertEquals("2026-12-07T00:00:00+01:00", json.at("/range/end").asString());
		assertEquals(true, json.at("/dataPoint/computed").asBoolean());
		JsonNode values = json.get("values");
		assertEquals(2, values.size(), json.toString());
		// no reference for this day: just plausible times for Berlin in early December
		assertBetween(values.get(0).get("timestamp").asString(), "2026-12-06T07:30", "2026-12-06T08:30");
		assertEquals("true", values.get(0).get("label").asString());
		assertBetween(values.get(1).get("timestamp").asString(), "2026-12-06T15:30", "2026-12-06T16:30");
	}

	@Test
	void dayLengthAtTheWinterSolstice() {
		CallToolResult result = new GetStateDurationsTool(historian(), TestData.MAPPER, TestData.CLOCK)
			.call(request(GetStateDurationsTool.NAME, Map.of("ids", List.of(-1), "begin", "2026-12-21", "end",
					"2026-12-22")));

		JsonNode json = json(result);
		JsonNode states = json.at("/dataPoints/0/intervals/0/states");
		JsonNode on = states.get(0).get("state").asInt() == 1 ? states.get(0) : states.get(1);
		// reference (timeanddate.com, Berlin): 7:39:07 = 27547 s
		assertEquals(27547, on.get("seconds").asLong(), 240, json.toString());
	}

	@Test
	void maximumSunAltitudeOfADay() {
		CallToolResult result = new GetStatisticsTool(historian(), TestData.MAPPER, TestData.CLOCK)
			.call(request(GetStatisticsTool.NAME, Map.of("ids", List.of(-2), "begin", "2026-12-21", "end",
					"2026-12-22")));

		JsonNode interval = json(result).at("/dataPoints/0/intervals/0");
		// reference: solar noon 12:04 at 14.1°
		assertEquals(14.1, interval.get("max").asDouble(), 0.3);
		assertTrue(interval.get("maxTime").asString().startsWith("2026-12-21T12:0"), interval.toString());
		assertEquals(288, interval.get("count").asInt());
	}

	@Test
	void archivedDataPointsStayCappedAtNow() {
		CallToolResult result = new GetStatisticsTool(historian(), TestData.MAPPER, TestData.CLOCK)
			.call(request(GetStatisticsTool.NAME, Map.of("ids", List.of(-2, 30), "begin", "today", "end",
					"tomorrow")));

		assertEquals("2026-12-05T12:00:00+01:00", json(result).at("/range/end").asString());
	}

	@Test
	void futureRangeOfAnArchivedDataPointIsAnError() {
		CallToolResult result = new GetTimeSeriesTool(historian(), TestData.MAPPER, TestData.CLOCK)
			.call(request(GetTimeSeriesTool.NAME, Map.of("id", 30, "begin", "tomorrow")));

		assertTrue(isError(result));
		assertTrue(text(result).contains("the end is at most now"), text(result));
	}

	@Test
	void stateWithoutChangeInTheRange() {
		CallToolResult result = new GetTimeSeriesTool(historian(), TestData.MAPPER, TestData.CLOCK)
			.call(request(GetTimeSeriesTool.NAME, Map.of("id", -1, "begin", "today+10h", "end", "today+11h")));

		assertTrue(isError(result));
		assertTrue(text(result).contains("does not change between"), text(result));
	}

	@Test
	void latestValueAndSearch() {
		HistorianReader historian = historian();
		JsonNode latest = json(new GetLatestValuesTool(historian, TestData.MAPPER, TestData.CLOCK)
			.call(request(GetLatestValuesTool.NAME, Map.of("ids", List.of(-1)))));
		assertEquals(1, latest.at("/dataPoints/0/value").asInt(), latest.toString());
		assertBetween(latest.at("/dataPoints/0/timestamp").asString(), "2026-12-05T07:30", "2026-12-05T08:30");

		JsonNode found = json(new SearchDataPointsTool(historian, TestData.MAPPER, TestData.CLOCK)
			.call(request(SearchDataPointsTool.NAME, Map.of("function", "Astronomie"))));
		assertEquals(2, found.get("dataPoints").size(), found.toString());
		for (JsonNode item : found.get("dataPoints")) {
			assertTrue(item.get("computed").asBoolean(), item.toString());
			if (item.get("id").asInt() == -1) {
				assertTrue(item.get("comment").asString().contains("sunrise"), item.toString());
			}
		}
	}

	@Test
	void counterDeltaRejectsComputedDataPoints() {
		CallToolResult result = new GetCounterDeltaTool(historian(), TestData.MAPPER, TestData.CLOCK)
			.call(request(GetCounterDeltaTool.NAME, Map.of("ids", List.of(-2), "begin", "today")));

		assertTrue(isError(result));
		assertTrue(text(result).contains("is not a meter"), text(result));
	}

}
