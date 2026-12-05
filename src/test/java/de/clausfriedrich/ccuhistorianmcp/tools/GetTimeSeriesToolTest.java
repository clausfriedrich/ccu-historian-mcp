package de.clausfriedrich.ccuhistorianmcp.tools;

import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.at;
import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.isError;
import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.request;
import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.text;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

import de.clausfriedrich.ccuhistorianmcp.historian.InMemoryHistorian;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

class GetTimeSeriesToolTest {

	private static CallToolResult call(InMemoryHistorian historian, Map<String, Object> args) {
		return new GetTimeSeriesTool(historian, TestData.MAPPER, TestData.CLOCK)
			.call(request(GetTimeSeriesTool.NAME, args));
	}

	private static InMemoryHistorian window() {
		return TestData.historian()
			.add(31, at("2026-12-05T08:00:00+01:00"), 1.0)
			.add(31, at("2026-12-05T08:30:00+01:00"), 0.0)
			.add(31, at("2026-12-05T09:00:00+01:00"), 1.0);
	}

	@Test
	void returnsValuesWithStateAndLabel() {
		String json = text(call(window(), Map.of("id", 31, "begin", "today")));

		assertTrue(json.contains("\"totalValues\":3"), json);
		assertTrue(json.contains("\"truncated\":false"), json);
		assertTrue(json.contains(
				"{\"timestamp\":\"2026-12-05T08:00:00+01:00\",\"value\":1,\"label\":\"true\",\"state\":2}"), json);
		assertTrue(json.contains("\"displayName\":\"Entfeuchter\""), json);
		assertFalse(json.contains("\"hint\""), json);
	}

	@Test
	void truncationIsMarkedWithTotal() {
		String json = text(call(window(), Map.of("id", 31, "begin", "today", "limit", 2)));

		assertTrue(json.contains("\"totalValues\":3"), json);
		assertTrue(json.contains("\"returned\":2"), json);
		assertTrue(json.contains("\"truncated\":true"), json);
		assertTrue(json.contains("Only the first 2 of 3 values"), json);
		assertFalse(json.contains("09:00:00"), json);
	}

	@Test
	void textValuesArePassedOn() {
		String json = text(call(TestData.historian().add(34, at("2026-12-05T10:00:00+01:00"), "Alarm Keller"),
				Map.of("id", 34, "begin", "today")));

		assertTrue(json.contains("\"value\":\"Alarm Keller\""), json);
	}

	@Test
	void noValuesIsAnErrorWithHistoryHint() {
		CallToolResult result = call(TestData.historian().add(34, at("2026-11-01T10:00:00+01:00"), "alt"),
				Map.of("id", 34, "begin", "today"));

		assertTrue(isError(result));
		assertTrue(text(result).contains("Last value: alt at 2026-11-01T10:00:00+01:00"), text(result));
		assertTrue(text(result).contains("historyDisabled"), text(result));
	}

	@Test
	void unknownIdIsAnError() {
		CallToolResult result = call(window(), Map.of("id", 4711, "begin", "today"));

		assertTrue(isError(result));
		assertTrue(text(result).contains("Unknown data point ID 4711"), text(result));
	}

}
