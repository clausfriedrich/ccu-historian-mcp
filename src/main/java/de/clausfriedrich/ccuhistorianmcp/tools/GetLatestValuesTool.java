package de.clausfriedrich.ccuhistorianmcp.tools;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import de.clausfriedrich.ccuhistorianmcp.analysis.TimeSpec;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint;
import de.clausfriedrich.ccuhistorianmcp.historian.HistorianReader;
import de.clausfriedrich.ccuhistorianmcp.historian.Sample;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * MCP tool {@code get_latest_values}: latest archived value with timestamp for
 * one or more data points.
 */
public class GetLatestValuesTool {

	public static final String NAME = "get_latest_values";

	private static final String INPUT_SCHEMA = """
			{
			  "type": "object",
			  "properties": {
			    "ids": {
			      "type": "array",
			      "items": { "type": "integer" },
			      "minItems": 1,
			      "maxItems": 20,
			      "description": "Historian IDs (field 'id' from search_datapoints)."
			    }
			  },
			  "required": ["ids"],
			  "additionalProperties": false
			}
			""";

	private static final String DESCRIPTION = """
			Returns the latest archived value of one or more data points (up to 20), with timestamp \
			and age. Use it for questions about the current state ('How warm is it in the office?', \
			'Is the window open?'). Check 'timestamp'/'ageSeconds': a value that is days old usually means \
			the sensor no longer reports. BOOL values are 0/1 with 'label' false/true. \
			Read-only.""";

	private final HistorianReader historian;

	private final McpJsonMapper mcpJsonMapper;

	private final Clock clock;

	public GetLatestValuesTool(HistorianReader historian, McpJsonMapper mcpJsonMapper, Clock clock) {
		this.historian = historian;
		this.mcpJsonMapper = mcpJsonMapper;
		this.clock = clock;
	}

	public SyncToolSpecification specification() {
		return SyncToolSpecification.builder()
			.tool(ToolSupport.tool(NAME, "Get latest values", DESCRIPTION, INPUT_SCHEMA, mcpJsonMapper))
			.callHandler((exchange, request) -> call(request))
			.build();
	}

	CallToolResult call(CallToolRequest request) {
		return ToolSupport.run(NAME, () -> {
			List<Long> ids = ToolSupport.ids(ToolSupport.args(request), "ids");
			Map<Long, DataPoint> byId = ToolSupport.dataPointsById(historian);
			List<Long> known = ids.stream().filter(byId::containsKey).toList();
			Map<Long, Sample> latest = historian.getLatestValues(known);
			Instant now = clock.instant();

			List<Map<String, Object>> entries = new ArrayList<>();
			for (long id : ids) {
				entries.add(entry(id, byId.get(id), latest.get(id), now));
			}
			ToolSupport.failIfAllFailed(entries);
			Map<String, Object> response = ToolSupport.response(null);
			response.put("now", TimeSpec.format(now));
			response.put("dataPoints", entries);
			return response;
		});
	}

	static Map<String, Object> entry(long id, DataPoint dp, Sample sample, Instant now) {
		if (dp == null) {
			return ToolSupport.unknownEntry(id);
		}
		Map<String, Object> entry = ToolSupport.header(dp);
		if (sample == null) {
			entry.put("error", ToolSupport.name(dp) + " has no archived values.");
			return entry;
		}
		putValue(entry, dp, sample, now);
		if (Boolean.TRUE.equals(dp.historyDisabled())) {
			entry.put("hint", ToolSupport.HISTORY_DISABLED_HINT);
		}
		return entry;
	}

	/** value, label, timestamp, ageSeconds and state of a sample. */
	static void putValue(Map<String, Object> entry, DataPoint dp, Sample sample, Instant now) {
		entry.put("value", ToolSupport.display(sample.value()));
		Double number = sample.number();
		if (number != null) {
			ToolSupport.putIfPresent(entry, "label", ToolSupport.stateLabel(dp, number));
		}
		entry.put("timestamp", TimeSpec.format(sample.timestamp()));
		entry.put("ageSeconds", Math.max(0, Duration.between(sample.time(), now).toSeconds()));
		entry.put("state", sample.state());
	}

}
