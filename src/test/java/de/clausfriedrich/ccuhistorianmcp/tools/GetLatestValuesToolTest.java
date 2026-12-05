package de.clausfriedrich.ccuhistorianmcp.tools;

import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.at;
import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.isError;
import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.request;
import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.text;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import de.clausfriedrich.ccuhistorianmcp.historian.InMemoryHistorian;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

class GetLatestValuesToolTest {

	private static CallToolResult call(InMemoryHistorian historian, Map<String, Object> args) {
		return new GetLatestValuesTool(historian, TestData.MAPPER, TestData.CLOCK)
			.call(request(GetLatestValuesTool.NAME, args));
	}

	@Test
	void latestValueWithTimestampAgeAndUnit() {
		InMemoryHistorian historian = TestData.historian()
			.add(30, at("2026-12-05T11:00:00+01:00"), 3.4)
			.add(30, at("2026-12-05T11:50:00+01:00"), 3.6)
			.add(31, at("2026-12-01T12:00:00+01:00"), 1.0);

		String json = text(call(historian, Map.of("ids", List.of(30, 31))));

		assertTrue(json.contains("\"value\":3.6"), json);
		assertTrue(json.contains("\"unit\":\"°C\""), json);
		assertTrue(json.contains("\"timestamp\":\"2026-12-05T11:50:00+01:00\""), json);
		assertTrue(json.contains("\"ageSeconds\":600"), json);
		assertTrue(json.contains("\"label\":\"true\""), json);
		assertTrue(json.contains("\"ageSeconds\":345600"), json); // 4 days
	}

	@Test
	void dataPointWithoutValuesAndUnknownId() {
		InMemoryHistorian historian = TestData.historian().add(30, at("2026-12-05T11:00:00+01:00"), 3.4);

		CallToolResult result = call(historian, Map.of("ids", List.of(30, 31, 999)));

		assertFalse(isError(result));
		assertTrue(text(result).contains("has no archived values"), text(result));
		assertTrue(text(result).contains("Unknown data point ID 999"), text(result));
	}

	@Test
	void tooManyIds() {
		List<Integer> ids = java.util.stream.IntStream.rangeClosed(1, 21).boxed().toList();

		CallToolResult result = call(TestData.historian(), Map.of("ids", ids));

		assertTrue(isError(result));
		assertTrue(text(result).contains("At most 20 IDs"), text(result));
	}

}
