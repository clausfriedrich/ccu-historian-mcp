package de.clausfriedrich.ccuhistorianmcp.tools;

import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.at;
import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.isError;
import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.request;
import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.text;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

import de.clausfriedrich.ccuhistorianmcp.historian.InMemoryHistorian;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

class GetDataPointDetailsToolTest {

	private static CallToolResult call(InMemoryHistorian historian, Map<String, Object> args) {
		return new GetDataPointDetailsTool(historian, TestData.MAPPER, TestData.CLOCK)
			.call(request(GetDataPointDetailsTool.NAME, args));
	}

	@Test
	void metadataLatestValueAndCountOfTheLast24Hours() {
		InMemoryHistorian historian = TestData.historian()
			.add(33, at("2026-12-03T10:00:00+01:00"), 0.0)
			.add(33, at("2026-12-05T08:00:00+01:00"), 1.0)
			.add(33, at("2026-12-05T09:00:00+01:00"), 2.0);

		String json = text(call(historian, Map.of("id", 33)));

		assertTrue(json.contains("\"interfaceId\":\"HmIP-RF\""), json);
		assertTrue(json.contains("\"parameter\":\"WINDOW_STATE\""), json);
		assertTrue(json.contains("\"room\":\"Bad, Keller\""), json);
		assertTrue(json.contains("\"maximum\":2.0"), json);
		assertTrue(json.contains("\"continuous\":false"), json);
		assertTrue(json.contains("\"historyDisabled\":false"), json);
		assertTrue(json.contains("\"timestamp\":\"2026-12-05T09:00:00+01:00\""), json);
		assertTrue(json.contains("\"begin\":\"2026-12-04T12:00:00+01:00\""), json);
		assertTrue(json.contains("\"count\":2"), json);
		assertTrue(json.contains("no texts for them"), json);
	}

	@Test
	void disabledRecordingIsExplained() {
		String json = text(call(TestData.historian().add(34, at("2026-11-01T10:00:00+01:00"), "alt"),
				Map.of("id", 34)));

		assertTrue(json.contains("\"historyDisabled\":true"), json);
		assertTrue(json.contains("\"historyString\":true"), json);
		assertTrue(json.contains("stores no new values"), json);
		assertTrue(json.contains("\"count\":0"), json);
	}

	@Test
	void unknownId() {
		assertTrue(isError(call(TestData.historian(), Map.of("id", 1))));
	}

}
