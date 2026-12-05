package de.clausfriedrich.ccuhistorianmcp.tools;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import de.clausfriedrich.ccuhistorianmcp.analysis.TimeSpec;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint.Attributes;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint.DataPointId;
import de.clausfriedrich.ccuhistorianmcp.historian.InMemoryHistorian;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;

/**
 * Made-up data points (no real addresses) and helpers for the tool tests.
 */
final class TestData {

	/** Fixed "now": Saturday 2026-12-05 12:00 local time. */
	static final Instant NOW = at("2026-12-05T12:00:00+01:00");

	static final Clock CLOCK = Clock.fixed(NOW, TimeSpec.ZONE);

	static final McpJsonMapper MAPPER = McpJsonDefaults.getMapper();

	static final DataPoint OUTSIDE = new DataPoint(30L, new DataPointId("BidCos-RF", "AEQ0000030:1", "TEMPERATURE"),
			true, false, false, new Attributes("Aussen", null, "Umwelt", "°C", "FLOAT", -40.0, 80.0, null));

	static final DataPoint DEHUMIDIFIER = new DataPoint(31L, new DataPointId("BidCos-RF", "AEQ0000031:1", "STATE"),
			false, false, false, new Attributes("Entfeuchter", "Keller", "Licht, Klima", "", "BOOL", 0.0, 1.0, null));

	static final DataPoint ENERGY = new DataPoint(32L, new DataPointId("BidCos-RF", "AEQ0000032:6", "ENERGY_COUNTER"),
			true, false, false, new Attributes("PC Energie", "Büro", null, "Wh", "FLOAT", 0.0, 838859.1, null));

	static final DataPoint MODE = new DataPoint(33L, new DataPointId("HmIP-RF", "000A0000000033:1", "WINDOW_STATE"),
			false, false, false, new Attributes("Fenster Bad", "Bad, Keller", null, "", "ENUM", 0.0, 2.0, null));

	static final DataPoint TEXT = new DataPoint(34L, new DataPointId("SysVar", "1234", "VALUE"), false, true, false,
			new Attributes("Meldung", null, null, "", "STRING", null, null, null), true, null);

	static final List<DataPoint> ALL = List.of(OUTSIDE, DEHUMIDIFIER, ENERGY, MODE, TEXT);

	private TestData() {
	}

	static Instant at(String iso) {
		return OffsetDateTime.parse(iso).toInstant();
	}

	static InMemoryHistorian historian() {
		return new InMemoryHistorian(ALL);
	}

	static CallToolRequest request(String name, Map<String, Object> args) {
		return CallToolRequest.builder().name(name).arguments(args).build();
	}

	static String text(CallToolResult result) {
		return ((TextContent) result.content().get(0)).text();
	}

	static boolean isError(CallToolResult result) {
		return Boolean.TRUE.equals(result.isError());
	}

}
