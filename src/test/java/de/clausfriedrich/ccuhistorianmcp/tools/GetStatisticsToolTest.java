package de.clausfriedrich.ccuhistorianmcp.tools;

import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.at;
import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.isError;
import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.request;
import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import de.clausfriedrich.ccuhistorianmcp.historian.HistorianException;
import de.clausfriedrich.ccuhistorianmcp.historian.InMemoryHistorian;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

class GetStatisticsToolTest {

	private static CallToolResult call(InMemoryHistorian historian, Map<String, Object> args) {
		return new GetStatisticsTool(historian, TestData.MAPPER, TestData.CLOCK)
			.call(request(GetStatisticsTool.NAME, args));
	}

	private static InMemoryHistorian night() {
		return TestData.historian()
			.add(30, at("2026-12-04T17:00:00+01:00"), 5.0) // before the range
			.add(30, at("2026-12-04T22:00:00+01:00"), 2.5)
			.add(30, at("2026-12-05T03:12:00+01:00"), -1.5)
			.add(30, at("2026-12-05T07:00:00+01:00"), 0.0);
	}

	@Test
	void lowestValueOfTheNightWithTimeUnitAndName() {
		String json = text(call(night(), Map.of("ids", List.of(30), "begin", "yesterday+18h", "end", "today+8h")));

		assertTrue(json.contains("\"begin\":\"2026-12-04T18:00:00+01:00\""), json);
		assertTrue(json.contains("\"end\":\"2026-12-05T08:00:00+01:00\""), json);
		assertTrue(json.contains("\"displayName\":\"Aussen\""), json);
		assertTrue(json.contains("\"unit\":\"°C\""), json);
		assertTrue(json.contains("\"min\":-1.5"), json);
		assertTrue(json.contains("\"minTime\":\"2026-12-05T03:12:00+01:00\""), json);
		assertTrue(json.contains("\"count\":3"), json);
		assertTrue(json.contains("\"timeZone\":\"Europe/Berlin\""), json);
	}

	@Test
	void intervalsWithoutValuesHaveCountZero() {
		String json = text(call(night(),
				Map.of("ids", List.of(30), "begin", "2026-12-04T22:00:00+01:00", "end", "2026-12-05T08:00:00+01:00",
						"interval", "5h")));

		assertTrue(json.contains("\"interval\":\"5h\""), json);
		// 5 h steps from local midnight of the begin day: 22-01 (cut), 01-06, 06-08 (cut)
		assertTrue(json.contains("\"intervalCount\":3"), json);
		assertFalse(json.contains("\"count\":0"), json);

		String sparse = text(call(night(), Map.of("ids", List.of(30), "begin", "2026-12-04T22:00:00+01:00", "end",
				"2026-12-05T08:00:00+01:00", "interval", "1h")));
		assertTrue(sparse.contains("\"count\":0"), sparse);
	}

	@Test
	void unknownIdNextToKnownIdIsReportedPerEntry() {
		CallToolResult result = call(night(), Map.of("ids", List.of(30, 999), "begin", "-1d"));

		assertFalse(isError(result));
		assertTrue(text(result).contains("Unknown data point ID 999"), text(result));
	}

	@Test
	void onlyUnknownIdsMakeTheCallFail() {
		CallToolResult result = call(night(), Map.of("ids", List.of(999), "begin", "-1d"));

		assertTrue(isError(result));
		assertTrue(text(result).contains("search_datapoints"), text(result));
	}

	@Test
	void rangeWithoutValuesNamesTheLastValue() {
		CallToolResult result = call(night(), Map.of("ids", List.of(30), "begin", "2026-12-05T08:00:00+01:00"));

		assertTrue(isError(result));
		assertTrue(text(result).contains("has no values between"), text(result));
		assertTrue(text(result).contains("Last value: 0 at 2026-12-05T07:00:00+01:00"), text(result));
	}

	@Test
	void textDataPointIsRejected() {
		CallToolResult result = call(night(), Map.of("ids", List.of(34), "begin", "-1d"));

		assertTrue(isError(result));
		assertTrue(text(result).contains("text values"), text(result));
	}

	@Test
	void invalidTimeAndIntervalGiveClearErrors() {
		assertTrue(text(call(night(), Map.of("ids", List.of(30), "begin", "gestern"))).contains("Invalid time"));
		assertTrue(text(call(night(), Map.of("ids", List.of(30), "begin", "-1d", "interval", "1y")))
			.contains("Invalid interval"));
		CallToolResult tooMany = call(night(), Map.of("ids", List.of(30), "begin", "-30d", "interval", "1m"));
		assertTrue(isError(tooMany));
		assertTrue(text(tooMany).contains("more than 1000 intervals"), text(tooMany));
	}

	@Test
	void longRangesAreReadInChunks() {
		InMemoryHistorian historian = night();
		call(historian, Map.of("ids", List.of(30), "begin", "-30d"));

		assertEquals(5, historian.rawCalls); // 30 days in pieces of 7 days
	}

	@Test
	void historianErrorBecomesToolError() {
		CallToolResult result = call(night().failWith(new HistorianException("The Historian is not reachable.")),
				Map.of("ids", List.of(30), "begin", "-1d"));

		assertTrue(isError(result));
		assertEquals("The Historian is not reachable.", text(result));
	}

}
