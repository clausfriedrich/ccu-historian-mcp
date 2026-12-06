package de.clausfriedrich.ccuhistorianmcp.tools;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
 * MCP tool {@code get_timeseries}: raw archived values of one data point in a
 * time range.
 */
public class GetTimeSeriesTool {

	public static final String NAME = "get_timeseries";

	public static final int DEFAULT_LIMIT = 500;

	public static final int MAX_LIMIT = 5000;

	private static final String INPUT_SCHEMA = """
			{
			  "type": "object",
			  "properties": {
			    "id": { "type": "integer", "description": "Historian ID (field 'id' from search_datapoints)." },
			    "begin": { "type": "string", "description": "Start of the range: %s." },
			    "end": { "type": "string", "description": "End of the range (exclusive), same forms as 'begin'. Default: now." },
			    "limit": {
			      "type": "integer",
			      "minimum": 1,
			      "maximum": %d,
			      "description": "Maximum number of values (default %d), the earliest come first."
			    }
			  },
			  "required": ["id", "begin"],
			  "additionalProperties": false
			}
			""".formatted(TimeSpec.FORMATS, MAX_LIMIT, DEFAULT_LIMIT);

	private static final String DESCRIPTION = """
			Returns the raw archived values (timestamp, value, state) of ONE data point in a time range, \
			oldest first. Use it to look at a course in detail, e.g. when exactly a window was opened. \
			For min/max/mean, runtimes or consumption use get_statistics, get_state_durations or \
			get_counter_delta instead: they compute on the server and need far less output. \
			A temperature sensor stores about 500 values per day; 'totalValues' and 'truncated' tell whether \
			values were cut off. 'state' is the Historian status: 2 is normal for CCU values, 0 means bad. \
			Read-only.""";

	private final HistorianReader historian;

	private final McpJsonMapper mcpJsonMapper;

	private final Clock clock;

	public GetTimeSeriesTool(HistorianReader historian, McpJsonMapper mcpJsonMapper, Clock clock) {
		this.historian = historian;
		this.mcpJsonMapper = mcpJsonMapper;
		this.clock = clock;
	}

	public SyncToolSpecification specification() {
		return SyncToolSpecification.builder()
			.tool(ToolSupport.tool(NAME, "Get time series", DESCRIPTION, INPUT_SCHEMA, mcpJsonMapper))
			.callHandler((exchange, request) -> call(request))
			.build();
	}

	CallToolResult call(CallToolRequest request) {
		return ToolSupport.run(NAME, () -> {
			Map<String, Object> args = ToolSupport.args(request);
			long id = ToolSupport.id(args, "id");
			TimeRange range = ToolSupport.range(args, clock.instant(), historian, List.of(id));
			int limit = Math.min(Math.max(ToolSupport.integer(args, "limit", DEFAULT_LIMIT), 1), MAX_LIMIT);
			DataPoint dp = ToolSupport.require(ToolSupport.dataPointsById(historian), id);

			List<Map<String, Object>> values = new ArrayList<>();
			long total = ToolSupport.forEachSample(historian, id, range, new ToolSupport.Budget(), sample -> {
				if (values.size() < limit) {
					values.add(value(dp, sample));
				}
			});
			if (total == 0) {
				Sample latest = historian.getLatestValues(List.of(id)).get(id);
				throw new ToolSupport.ToolInputException(ToolSupport.noDataMessage(dp, range, latest));
			}

			Map<String, Object> response = ToolSupport.response(range);
			response.put("dataPoint", ToolSupport.header(dp));
			response.put("totalValues", total);
			response.put("returned", values.size());
			response.put("truncated", values.size() < total);
			if (values.size() < total) {
				response.put("hint", "Only the first " + values.size() + " of " + total
						+ " values are returned. Use a shorter range, a larger 'limit' (max " + MAX_LIMIT
						+ ") or get_statistics with an interval.");
			}
			response.put("values", values);
			return response;
		});
	}

	private static Map<String, Object> value(DataPoint dp, Sample sample) {
		Map<String, Object> value = new LinkedHashMap<>();
		value.put("timestamp", TimeSpec.format(sample.timestamp()));
		value.put("value", ToolSupport.display(sample.value()));
		Double number = sample.number();
		if (number != null) {
			ToolSupport.putIfPresent(value, "label", ToolSupport.stateLabel(dp, number));
		}
		value.put("state", sample.state());
		return value;
	}

}
