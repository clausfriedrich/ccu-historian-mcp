package de.clausfriedrich.ccuhistorianmcp.tools;

import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.at;
import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.isError;
import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.request;
import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.text;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import de.clausfriedrich.ccuhistorianmcp.historian.InMemoryHistorian;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

class GetStateDurationsToolTest {

	private static CallToolResult call(InMemoryHistorian historian, Map<String, Object> args) {
		return new GetStateDurationsTool(historian, TestData.MAPPER, TestData.CLOCK)
			.call(request(GetStateDurationsTool.NAME, args));
	}

	@Test
	void runtimeOfThePreviousDayWithStateFromBefore() {
		InMemoryHistorian historian = TestData.historian()
			.add(31, at("2026-12-03T22:00:00+01:00"), 1.0) // on since the day before
			.add(31, at("2026-12-04T02:00:00+01:00"), 0.0)
			.add(31, at("2026-12-04T10:00:00+01:00"), 1.0)
			.add(31, at("2026-12-04T13:30:00+01:00"), 0.0);

		String json = text(call(historian, Map.of("ids", List.of(31), "begin", "yesterday", "end", "today")));

		assertTrue(json.contains("\"stateAtBegin\":1"), json);
		// on 00-02 and 10-13:30 = 5.5 h
		assertTrue(json.contains("\"state\":1,\"label\":\"true\",\"seconds\":19800,\"duration\":\"5h 30m 00s\""),
				json);
		assertTrue(json.contains("\"percent\":22.9"), json);
		assertTrue(json.contains("\"state\":0,\"label\":\"false\",\"seconds\":66600"), json);
		assertTrue(json.contains("\"values\":3"), json);
	}

	@Test
	void timeAfterNowIsNotCounted() {
		InMemoryHistorian historian = TestData.historian().add(31, at("2026-12-05T06:00:00+01:00"), 1.0);

		String json = text(call(historian, Map.of("ids", List.of(31), "begin", "today", "end", "today+1d")));

		assertTrue(json.contains("\"end\":\"2026-12-05T12:00:00+01:00\""), json);
		assertTrue(json.contains("\"state\":1,\"label\":\"true\",\"seconds\":21600"), json);
		assertTrue(json.contains("\"unknownSeconds\":21600"), json);
	}

	@Test
	void enumStatesWithoutLabel() {
		InMemoryHistorian historian = TestData.historian()
			.add(33, at("2026-12-05T00:00:00+01:00"), 0.0)
			.add(33, at("2026-12-05T06:00:00+01:00"), 2.0);

		String json = text(call(historian, Map.of("ids", List.of(33), "begin", "today", "interval", "1d")));

		assertTrue(json.contains("\"state\":2,\"seconds\":21600"), json);
		assertTrue(json.contains("\"changes\":1"), json);
	}

	@Test
	void stateFromAnOldValueIsMarked() {
		// the device last reported months ago
		InMemoryHistorian historian = TestData.historian().add(31, at("2026-07-05T21:52:00+02:00"), 0.0);

		String json = text(call(historian, Map.of("ids", List.of(31), "begin", "yesterday", "end", "today")));

		assertTrue(json.contains("\"valuesInRange\":0"), json);
		assertTrue(json.contains("\"lastValueTime\":\"2026-07-05T21:52:00+02:00\""), json);
		assertTrue(json.contains("may no longer report"), json);
		assertTrue(json.contains("\"state\":0,\"label\":\"false\",\"seconds\":86400"), json);
	}

	@Test
	void measuredValueIsRejected() {
		CallToolResult result = call(TestData.historian().add(30, at("2026-12-05T06:00:00+01:00"), 1.0),
				Map.of("ids", List.of(30), "begin", "today"));

		assertTrue(isError(result));
		assertTrue(text(result).contains("works only for BOOL, ENUM and ALARM"), text(result));
	}

}
