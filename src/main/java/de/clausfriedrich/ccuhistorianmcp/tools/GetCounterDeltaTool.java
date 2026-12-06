package de.clausfriedrich.ccuhistorianmcp.tools;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import de.clausfriedrich.ccuhistorianmcp.analysis.CounterDelta;
import de.clausfriedrich.ccuhistorianmcp.analysis.IntervalSpec;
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
 * MCP tool {@code get_counter_delta}: consumption from meter readings (e.g.
 * energy counter) per interval, with overflow and reset detection.
 */
public class GetCounterDeltaTool {

	public static final String NAME = "get_counter_delta";

	/** Data types this tool accepts. */
	static final Set<String> TYPES = Set.of("FLOAT", "INTEGER");

	private static final String INPUT_SCHEMA = """
			{
			  "type": "object",
			  "properties": {
			    "ids": {
			      "type": "array",
			      "items": { "type": "integer" },
			      "minItems": 1,
			      "maxItems": 20,
			      "description": "Historian IDs of meter readings (e.g. ENERGY_COUNTER, GAS_COUNTER, RAIN_COUNTER)."
			    },
			    "begin": { "type": "string", "description": "Start of the range: %s." },
			    "end": { "type": "string", "description": "End of the range (exclusive), same forms as 'begin'. Default: now." },
			    "interval": {
			      "type": "string",
			      "description": "Optional interval: %s. Without it: one result for the whole range."
			    }
			  },
			  "required": ["ids", "begin"],
			  "additionalProperties": false
			}
			""".formatted(TimeSpec.FORMATS, IntervalSpec.FORMATS);

	private static final String DESCRIPTION = """
			Computes the consumption of meter readings that only count up (energy in Wh, gas, rain, \
			operating hours), optionally per interval: 'How much energy did the PC use yesterday?', \
			'daily consumption of the last week' (interval '1d'). The increase between two readings counts \
			for the interval of the later reading; the reference for the first one is the last reading \
			before the range (up to 31 days back). A drop of the reading is detected as 'overflows' (counter \
			wrapped at its maximum) or 'resets' (counter restarted at 0, e.g. after a power failure) and \
			counted correctly; small drops are ignored as glitches ('ignoredDrops'). Do not use it for \
			measured values like power in W: use get_statistics for those. Read-only.""";

	private final HistorianReader historian;

	private final McpJsonMapper mcpJsonMapper;

	private final Clock clock;

	public GetCounterDeltaTool(HistorianReader historian, McpJsonMapper mcpJsonMapper, Clock clock) {
		this.historian = historian;
		this.mcpJsonMapper = mcpJsonMapper;
		this.clock = clock;
	}

	public SyncToolSpecification specification() {
		return SyncToolSpecification.builder()
			.tool(ToolSupport.tool(NAME, "Get counter delta", DESCRIPTION, INPUT_SCHEMA, mcpJsonMapper))
			.callHandler((exchange, request) -> call(request))
			.build();
	}

	CallToolResult call(CallToolRequest request) {
		return ToolSupport.run(NAME, () -> {
			Map<String, Object> args = ToolSupport.args(request);
			List<Long> ids = ToolSupport.ids(args, "ids");
			TimeRange range = ToolSupport.range(args, clock.instant());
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
		if (dp.isComputed()) {
			return ToolSupport.errorEntry(dp, ToolSupport.name(dp) + " is computed by the server and is not a meter; "
					+ "use get_statistics, get_state_durations or get_timeseries.");
		}
		if (!TYPES.contains(dp.type()) || !dp.isNumeric()) {
			return ToolSupport.errorEntry(dp, ToolSupport.name(dp) + " has type " + dp.type() + "; " + NAME
					+ " works only for numeric meter readings (FLOAT, INTEGER). Use get_state_durations for "
					+ "BOOL/ENUM/ALARM.");
		}
		Sample baseline = ToolSupport.lastSampleBefore(historian, id, range.begin(), budget).orElse(null);
		CounterDelta counter = new CounterDelta(intervals, baseline, dp.maximumValue());
		long count = ToolSupport.forEachSample(historian, id, range, budget, counter);
		if (count == 0) {
			Sample latest = historian.getLatestValues(List.of(id)).get(id);
			return ToolSupport.errorEntry(dp, ToolSupport.noDataMessage(dp, range, latest));
		}

		Map<String, Object> entry = ToolSupport.header(dp);
		if (baseline != null) {
			entry.put("startValue", ToolSupport.plain(baseline.number()));
			entry.put("startTime", TimeSpec.format(baseline.timestamp()));
		}
		else {
			Sample first = counter.firstSample();
			entry.put("startValue", ToolSupport.plain(first.number()));
			entry.put("startTime", TimeSpec.format(first.timestamp()));
			entry.put("hint", "No reading within 31 days before the begin; counting starts at the first reading "
					+ "in the range, so consumption before it is missing.");
		}
		Sample last = counter.lastSample();
		entry.put("endValue", ToolSupport.plain(last.number()));
		entry.put("endTime", TimeSpec.format(last.timestamp()));

		double total = 0;
		int overflows = 0, resets = 0, ignored = 0;
		List<Map<String, Object>> results = new ArrayList<>();
		for (CounterDelta.Result r : counter.results()) {
			total += r.delta();
			overflows += r.overflows();
			resets += r.resets();
			ignored += r.ignoredDrops();
			results.add(toJson(r));
		}
		entry.put("totalDelta", ToolSupport.rounded(total));
		if (overflows > 0) {
			entry.put("overflows", overflows);
		}
		if (resets > 0) {
			entry.put("resets", resets);
		}
		if (ignored > 0) {
			entry.put("ignoredDrops", ignored);
		}
		if (Boolean.TRUE.equals(dp.historyDisabled())) {
			entry.merge("hint", ToolSupport.HISTORY_DISABLED_HINT, (a, b) -> a + " " + b);
		}
		entry.put("intervals", results);
		return entry;
	}

	private static Map<String, Object> toJson(CounterDelta.Result r) {
		Map<String, Object> json = ToolSupport.rangeJson(r.interval());
		json.put("delta", ToolSupport.rounded(r.delta()));
		json.put("values", r.values());
		if (r.overflows() > 0) {
			json.put("overflows", r.overflows());
		}
		if (r.resets() > 0) {
			json.put("resets", r.resets());
		}
		if (r.ignoredDrops() > 0) {
			json.put("ignoredDrops", r.ignoredDrops());
		}
		return json;
	}

}
