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

class GetCounterDeltaToolTest {

	private static CallToolResult call(InMemoryHistorian historian, Map<String, Object> args) {
		return new GetCounterDeltaTool(historian, TestData.MAPPER, TestData.CLOCK)
			.call(request(GetCounterDeltaTool.NAME, args));
	}

	@Test
	void dailyConsumptionWithOverflow() {
		InMemoryHistorian historian = TestData.historian()
			.add(32, at("2026-12-03T23:50:00+01:00"), 838000.0)
			.add(32, at("2026-12-04T12:00:00+01:00"), 838800.0)
			.add(32, at("2026-12-04T23:00:00+01:00"), 100.0)
			.add(32, at("2026-12-05T06:00:00+01:00"), 400.0);

		String json = text(call(historian, Map.of("ids", List.of(32), "begin", "yesterday", "interval", "1d")));

		assertTrue(json.contains("\"startValue\":838000"), json);
		assertTrue(json.contains("\"startTime\":\"2026-12-03T23:50:00+01:00\""), json);
		assertTrue(json.contains("\"unit\":\"Wh\""), json);
		// 800 + (838859.1 - 838800) + 100
		assertTrue(json.contains("\"delta\":959.1,\"values\":2,\"overflows\":1"), json);
		assertTrue(json.contains("\"delta\":300,\"values\":1"), json);
		assertTrue(json.contains("\"totalDelta\":1259.1"), json);
		assertFalse(json.contains("\"hint\""), json);
	}

	@Test
	void withoutEarlierReadingAHintIsGiven() {
		InMemoryHistorian historian = TestData.historian()
			.add(32, at("2026-12-05T01:00:00+01:00"), 100.0)
			.add(32, at("2026-12-05T02:00:00+01:00"), 150.0);

		String json = text(call(historian, Map.of("ids", List.of(32), "begin", "today")));

		assertTrue(json.contains("\"totalDelta\":50"), json);
		assertTrue(json.contains("No reading within 31 days before the begin"), json);
	}

	@Test
	void switchIsRejected() {
		CallToolResult result = call(TestData.historian().add(31, at("2026-12-05T06:00:00+01:00"), 1.0),
				Map.of("ids", List.of(31), "begin", "today"));

		assertTrue(isError(result));
		assertTrue(text(result).contains("get_state_durations"), text(result));
	}

}
