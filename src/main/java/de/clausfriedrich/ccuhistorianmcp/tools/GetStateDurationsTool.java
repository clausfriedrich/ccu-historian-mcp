package de.clausfriedrich.ccuhistorianmcp.tools;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import de.clausfriedrich.ccuhistorianmcp.analysis.StateDurations;
import de.clausfriedrich.ccuhistorianmcp.analysis.TimeRange;
import de.clausfriedrich.ccuhistorianmcp.analysis.TimeSpec;
import de.clausfriedrich.ccuhistorianmcp.analysis.IntervalSpec;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint;
import de.clausfriedrich.ccuhistorianmcp.historian.HistorianReader;
import de.clausfriedrich.ccuhistorianmcp.historian.Sample;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * MCP tool {@code get_state_durations}: how long BOOL/ENUM/ALARM data points
 * were in which state, and how often they changed.
 */
public class GetStateDurationsTool {

	public static final String NAME = "get_state_durations";

	/** Data types this tool accepts. */
	static final Set<String> TYPES = Set.of("BOOL", "ENUM", "ALARM");

	private static final String INPUT_SCHEMA = """
			{
			  "type": "object",
			  "properties": {
			    "ids": {
			      "type": "array",
			      "items": { "type": "integer" },
			      "minItems": 1,
			      "maxItems": 20,
			      "description": "Historian IDs of BOOL, ENUM or ALARM data points."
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
			Computes for BOOL, ENUM and ALARM data points how long each state lasted and how often it was \
			entered, optionally per interval. Use it for runtimes and switching frequency: 'How long did the \
			dehumidifier run yesterday?' (begin 'yesterday', end 'today'; state 1 = on), 'How often was the \
			window opened this week?', 'daily runtime of the pump' (interval '1d'). The state at the begin \
			comes from the last value before it; if there is none, that time is reported as 'unknownSeconds'. \
			BOOL/ALARM states are 0/1 (label false/true), ENUM states are numbers (the Historian has no texts \
			for them; see get_datapoint_details). Time after now is not counted. Read-only.""";

	private final HistorianReader historian;

	private final McpJsonMapper mcpJsonMapper;

	private final Clock clock;

	public GetStateDurationsTool(HistorianReader historian, McpJsonMapper mcpJsonMapper, Clock clock) {
		this.historian = historian;
		this.mcpJsonMapper = mcpJsonMapper;
		this.clock = clock;
	}

	public SyncToolSpecification specification() {
		return SyncToolSpecification.builder()
			.tool(ToolSupport.tool(NAME, "Get state durations", DESCRIPTION, INPUT_SCHEMA, mcpJsonMapper))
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
		if (!TYPES.contains(dp.type()) || !dp.isNumeric()) {
			return ToolSupport.errorEntry(dp, ToolSupport.name(dp) + " has type " + dp.type() + "; " + NAME
					+ " works only for BOOL, ENUM and ALARM. Use get_statistics for measured values.");
		}
		Double initial = historian.getHeldValueAt(id, range.begin()).map(Sample::number).orElse(null);
		StateDurations durations = new StateDurations(intervals, initial);
		long count = ToolSupport.forEachSample(historian, id, range, budget, durations);
		if (count == 0 && initial == null) {
			Sample latest = historian.getLatestValues(List.of(id)).get(id);
			return ToolSupport.errorEntry(dp, ToolSupport.noDataMessage(dp, range, latest));
		}

		Map<String, Object> entry = ToolSupport.header(dp);
		entry.put("valuesInRange", count);
		if (initial != null) {
			entry.put("stateAtBegin", ToolSupport.plain(initial));
		}
		if (count == 0) {
			// the whole result rests on one old value: say how old it is
			Sample latest = historian.getLatestValues(List.of(id)).get(id);
			if (latest != null) {
				entry.put("lastValueTime", TimeSpec.format(latest.timestamp()));
				entry.put("hint", "No values in the range; the state is held from the last value at "
						+ TimeSpec.format(latest.timestamp())
						+ ". If that is long ago, the device may no longer report.");
			}
		}
		if (Boolean.TRUE.equals(dp.historyDisabled())) {
			entry.merge("hint", ToolSupport.HISTORY_DISABLED_HINT, (a, b) -> a + " " + b);
		}
		List<Map<String, Object>> results = new ArrayList<>();
		for (StateDurations.Result r : durations.results()) {
			results.add(toJson(dp, r));
		}
		entry.put("intervals", results);
		return entry;
	}

	private static Map<String, Object> toJson(DataPoint dp, StateDurations.Result r) {
		Map<String, Object> json = ToolSupport.rangeJson(r.interval());
		long total = r.unknownMillis();
		for (StateDurations.StateResult s : r.states()) {
			total += s.durationMillis();
		}
		List<Map<String, Object>> states = new ArrayList<>();
		for (StateDurations.StateResult s : r.states()) {
			Map<String, Object> state = new LinkedHashMap<>();
			state.put("state", ToolSupport.plain(s.state()));
			ToolSupport.putIfPresent(state, "label", ToolSupport.stateLabel(dp, s.state()));
			state.put("seconds", Math.round(s.durationMillis() / 1000.0));
			state.put("duration", readable(s.durationMillis()));
			if (total > 0) {
				state.put("percent", Math.round(s.durationMillis() * 1000.0 / total) / 10.0);
			}
			state.put("changes", s.changes());
			states.add(state);
		}
		json.put("states", states);
		if (r.unknownMillis() > 0) {
			json.put("unknownSeconds", Math.round(r.unknownMillis() / 1000.0));
		}
		json.put("values", r.values());
		return json;
	}

	/** e.g. "2h 05m 30s" */
	static String readable(long millis) {
		Duration d = Duration.ofMillis(millis).plusMillis(500).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
		long days = d.toDays();
		String hms = String.format("%dh %02dm %02ds", d.toHoursPart(), d.toMinutesPart(), d.toSecondsPart());
		return days > 0 ? days + "d " + hms : hms;
	}

}
