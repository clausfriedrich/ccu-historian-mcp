package de.clausfriedrich.ccuhistorianmcp.tools;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import de.clausfriedrich.ccuhistorianmcp.analysis.IntervalSpec;
import de.clausfriedrich.ccuhistorianmcp.analysis.Statistics;
import de.clausfriedrich.ccuhistorianmcp.analysis.TimeRange;
import de.clausfriedrich.ccuhistorianmcp.analysis.TimeSpec;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint;
import de.clausfriedrich.ccuhistorianmcp.historian.HistorianReader;
import de.clausfriedrich.ccuhistorianmcp.historian.Sample;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * MCP tool {@code get_statistics}: min/max with time, mean, first/last value and
 * count per data point and interval, computed on the server.
 */
public class GetStatisticsTool {

	public static final String NAME = "get_statistics";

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
			    },
			    "begin": { "type": "string", "description": "Start of the range: %s." },
			    "end": { "type": "string", "description": "End of the range (exclusive), same forms as 'begin'. Default: now." },
			    "interval": {
			      "type": "string",
			      "description": "Optional interval: %s. Days start at local midnight. Without it: one result for the whole range."
			    }
			  },
			  "required": ["ids", "begin"],
			  "additionalProperties": false
			}
			""".formatted(TimeSpec.FORMATS, IntervalSpec.FORMATS);

	private static final String DESCRIPTION = """
			Computes statistics of numeric data points over a time range, optionally per interval: \
			minimum and maximum each with the time they occurred, time-weighted mean, first and last value, \
			and number of values. Use it for questions like 'How cold was it last night?' \
			(begin 'yesterday+18h', end 'today+8h'), 'daily maximum of the last week' \
			(interval '1d') or 'average humidity in November'. Several data points (up to 20) can be compared \
			in one call. Intervals without values have count 0; nothing is interpolated. \
			For runtimes of switches use get_state_durations, for meter readings get_counter_delta. \
			Read-only.""";

	private final HistorianReader historian;

	private final McpJsonMapper mcpJsonMapper;

	private final Clock clock;

	public GetStatisticsTool(HistorianReader historian, McpJsonMapper mcpJsonMapper, Clock clock) {
		this.historian = historian;
		this.mcpJsonMapper = mcpJsonMapper;
		this.clock = clock;
	}

	public SyncToolSpecification specification() {
		return SyncToolSpecification.builder()
			.tool(ToolSupport.tool(NAME, "Get statistics", DESCRIPTION, INPUT_SCHEMA, mcpJsonMapper))
			.callHandler((exchange, request) -> call(request))
			.build();
	}

	CallToolResult call(CallToolRequest request) {
		return ToolSupport.run(NAME, () -> {
			Map<String, Object> args = ToolSupport.args(request);
			List<Long> ids = ToolSupport.ids(args, "ids");
			TimeRange range = ToolSupport.range(args, clock.instant(), historian, ids);
			String intervalText = ToolSupport.string(args, "interval");
			List<TimeRange> intervals = Intervals.of(intervalText, range, ids.size());
			Map<Long, DataPoint> byId = ToolSupport.dataPointsById(historian);
			ToolSupport.Budget budget = new ToolSupport.Budget();

			List<Map<String, Object>> entries = new ArrayList<>();
			for (long id : ids) {
				entries.add(entry(id, byId.get(id), range, intervals, budget));
			}
			ToolSupport.failIfAllFailed(entries);
			Map<String, Object> response = ToolSupport.response(range);
			Intervals.put(response, intervalText, intervals);
			response.put("dataPoints", entries);
			return response;
		});
	}

	private Map<String, Object> entry(long id, DataPoint dp, TimeRange range, List<TimeRange> intervals,
			ToolSupport.Budget budget) {
		if (dp == null) {
			return ToolSupport.unknownEntry(id);
		}
		try {
			ToolSupport.requireNumeric(dp, NAME);
			Statistics statistics = new Statistics(intervals, Boolean.TRUE.equals(dp.continuous()));
			long count = ToolSupport.forEachSample(historian, id, range, budget, statistics);
			Map<String, Object> entry = ToolSupport.header(dp);
			if (count == 0) {
				Sample latest = historian.getLatestValues(List.of(id)).get(id);
				entry.put("error", ToolSupport.noDataMessage(dp, range, latest));
				return entry;
			}
			entry.put("totalValues", count);
			entry.put("meanMethod", statistics.meanMethod());
			if (Boolean.TRUE.equals(dp.historyDisabled())) {
				entry.put("hint", ToolSupport.HISTORY_DISABLED_HINT);
			}
			List<Map<String, Object>> results = new ArrayList<>();
			for (Statistics.Result r : statistics.results()) {
				results.add(toJson(dp, r));
			}
			entry.put("intervals", results);
			return entry;
		}
		catch (ToolSupport.ToolInputException e) {
			return ToolSupport.errorEntry(dp, e.getMessage());
		}
	}

	private static Map<String, Object> toJson(DataPoint dp, Statistics.Result r) {
		Map<String, Object> json = ToolSupport.rangeJson(r.interval());
		json.put("count", r.count());
		if (r.count() > 0) {
			json.put("min", ToolSupport.plain(r.min()));
			json.put("minTime", TimeSpec.format(r.minTime()));
			json.put("max", ToolSupport.plain(r.max()));
			json.put("maxTime", TimeSpec.format(r.maxTime()));
			json.put("mean", ToolSupport.rounded(r.mean()));
			json.put("first", ToolSupport.plain(r.first()));
			json.put("firstTime", TimeSpec.format(r.firstTime()));
			json.put("last", ToolSupport.plain(r.last()));
			json.put("lastTime", TimeSpec.format(r.lastTime()));
		}
		return json;
	}

}
