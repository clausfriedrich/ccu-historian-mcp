package de.clausfriedrich.ccuhistorianmcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint.Attributes;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint.DataPointId;
import de.clausfriedrich.ccuhistorianmcp.historian.HistorianException;
import de.clausfriedrich.ccuhistorianmcp.historian.InMemoryHistorian;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;

class SearchDataPointsToolTest {

	private static final List<DataPoint> DATA = List.of(
			new DataPoint(12L, new DataPointId("HmIP-RF", "000A00000000A1:1", "ACTUAL_TEMPERATURE"), true, false,
					false, new Attributes("Temperatur Bad", "Bad", "Heizung", "°C", "FLOAT", -3276.8, 3276.7, null)),
			new DataPoint(13L, new DataPointId("HmIP-RF", "000A00000000A2:1", "STATE"), false, true, false,
					new Attributes("Fenster Bad", null, null, "", "BOOL", 0.0, 1.0, null)));

	private static String text(CallToolResult result) {
		return ((TextContent) result.content().get(0)).text();
	}

	private static CallToolRequest request(Map<String, Object> args) {
		return CallToolRequest.builder().name(SearchDataPointsTool.NAME).arguments(args).build();
	}

	@Test
	void toolIsMarkedReadOnly() {
		SyncToolSpecification spec = new SearchDataPointsTool(new InMemoryHistorian(DATA), McpJsonDefaults.getMapper(), TestData.CLOCK).specification();

		assertEquals(SearchDataPointsTool.NAME, spec.tool().name());
		assertTrue(spec.tool().annotations().readOnlyHint());
		assertFalse(spec.tool().annotations().destructiveHint());
		assertEquals("object", spec.tool().inputSchema().get("type"));
		assertTrue(((Map<?, ?>) spec.tool().inputSchema().get("properties")).containsKey("room"));
	}

	@Test
	void returnsCompactJson() {
		SearchDataPointsTool tool = new SearchDataPointsTool(new InMemoryHistorian(DATA), McpJsonDefaults.getMapper(), TestData.CLOCK);

		CallToolResult result = tool.call(request(Map.of("text", "bad", "limit", 1)));

		assertFalse(Boolean.TRUE.equals(result.isError()));
		String json = text(result);
		assertTrue(json.contains("\"totalMatches\":2"), json);
		assertTrue(json.contains("\"returned\":1"), json);
		assertTrue(json.contains("\"hint\""), json);
		assertTrue(json.contains("\"id\":12"), json);
		assertTrue(json.contains("\"iseName\":\"HmIP-RF.000A00000000A1:1.ACTUAL_TEMPERATURE\""), json);
		assertTrue(json.contains("\"room\":\"Bad\""), json);
		assertFalse(json.contains("\"id\":13"), json);
	}

	@Test
	void omitsEmptyFields() {
		SearchDataPointsTool tool = new SearchDataPointsTool(new InMemoryHistorian(DATA), McpJsonDefaults.getMapper(), TestData.CLOCK);

		String json = text(tool.call(request(Map.of("text", "fenster"))));

		assertFalse(json.contains("\"unit\""), json);
		assertFalse(json.contains("\"room\""), json);
		assertTrue(json.contains("\"historyDisabled\":true"), json);
	}

	@Test
	void latestValueOnlyOnRequest() {
		InMemoryHistorian historian = new InMemoryHistorian(DATA).add(12, TestData.at("2026-12-05T11:55:00+01:00"),
				21.5);
		SearchDataPointsTool tool = new SearchDataPointsTool(historian, McpJsonDefaults.getMapper(), TestData.CLOCK);

		String without = text(tool.call(request(Map.of("text", "bad"))));
		String with = text(tool.call(request(Map.of("text", "bad", "includeLatestValue", true))));

		assertFalse(without.contains("\"value\""), without);
		assertTrue(with.contains("\"value\":21.5,\"timestamp\":\"2026-12-05T11:55:00+01:00\",\"ageSeconds\":300"),
				with);
		assertTrue(with.contains("\"value\":null"), with); // data point 13 has no values
	}

	@Test
	void historianErrorBecomesToolError() {
		SearchDataPointsTool tool = new SearchDataPointsTool(
				new InMemoryHistorian(DATA).failWith(new HistorianException("The Historian is not reachable.")),
				McpJsonDefaults.getMapper(), TestData.CLOCK);

		CallToolResult result = tool.call(request(Map.of()));

		assertTrue(result.isError());
		assertEquals("The Historian is not reachable.", text(result));
	}

}
