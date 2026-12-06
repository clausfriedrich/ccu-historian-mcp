package de.clausfriedrich.ccuhistorianmcp.tools;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import de.clausfriedrich.ccuhistorianmcp.analysis.TimeRange;
import de.clausfriedrich.ccuhistorianmcp.analysis.TimeSpec;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint.Attributes;
import de.clausfriedrich.ccuhistorianmcp.historian.HistorianReader;
import de.clausfriedrich.ccuhistorianmcp.historian.Sample;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * MCP tool {@code get_datapoint_details}: all metadata of one data point, its
 * latest value and the number of values in a range.
 * <p>
 * The total number of values and the time of the first value are not offered:
 * the Historian's JSON-RPC interface has no method for them.
 */
public class GetDataPointDetailsTool {

	public static final String NAME = "get_datapoint_details";

	static final String DEFAULT_BEGIN = "-24h";

	private static final String INPUT_SCHEMA = """
			{
			  "type": "object",
			  "properties": {
			    "id": { "type": "integer", "description": "Historian ID (field 'id' from search_datapoints)." },
			    "begin": { "type": "string", "description": "Start of the range in which values are counted: %s. Default: '-24h'." },
			    "end": { "type": "string", "description": "End of that range (exclusive). Default: now." }
			  },
			  "required": ["id"],
			  "additionalProperties": false
			}
			""".formatted(TimeSpec.FORMATS);

	private static final String DESCRIPTION = """
			Returns everything the Historian knows about ONE data point: interface, address, parameter, \
			display name, room, function, comment, unit, type, minimum/maximum, whether it is continuous, \
			whether recording is switched off (historyDisabled) or hidden, the latest value with time, and \
			the number of values in a range (default: last 24 hours) as a measure of how often it reports. \
			Use it before an evaluation when the type or meaning of a data point is unclear, or to check \
			whether a sensor still reports. The Historian has no texts for ENUM values and no total count \
			or first timestamp of the archive. Read-only.""";

	private final HistorianReader historian;

	private final McpJsonMapper mcpJsonMapper;

	private final Clock clock;

	public GetDataPointDetailsTool(HistorianReader historian, McpJsonMapper mcpJsonMapper, Clock clock) {
		this.historian = historian;
		this.mcpJsonMapper = mcpJsonMapper;
		this.clock = clock;
	}

	public SyncToolSpecification specification() {
		return SyncToolSpecification.builder()
			.tool(ToolSupport.tool(NAME, "Get data point details", DESCRIPTION, INPUT_SCHEMA, mcpJsonMapper))
			.callHandler((exchange, request) -> call(request))
			.build();
	}

	CallToolResult call(CallToolRequest request) {
		return ToolSupport.run(NAME, () -> {
			Map<String, Object> args = ToolSupport.args(request);
			long id = ToolSupport.id(args, "id");
			Instant now = clock.instant();
			String begin = ToolSupport.string(args, "begin");
			TimeRange range = ToolSupport.range(begin == null || begin.isBlank() ? DEFAULT_BEGIN : begin,
					ToolSupport.string(args, "end"), now, historian, List.of(id));
			DataPoint dp = ToolSupport.require(ToolSupport.dataPointsById(historian), id);

			Map<String, Object> response = ToolSupport.response(null);
			Map<String, Object> details = ToolSupport.header(dp);
			details.putAll(metadata(dp));
			response.put("dataPoint", details);

			Sample latest = historian.getLatestValues(List.of(id)).get(id);
			if (latest != null) {
				Map<String, Object> value = new LinkedHashMap<>();
				GetLatestValuesTool.putValue(value, dp, latest, now);
				response.put("latestValue", value);
			}
			else {
				response.put("latestValue", null);
			}

			Map<String, Object> counted = ToolSupport.rangeJson(range);
			counted.put("count", ToolSupport.forEachSample(historian, id, range, new ToolSupport.Budget(), s -> {
			}));
			response.put("valuesInRange", counted);

			StringBuilder hint = new StringBuilder();
			if (Boolean.TRUE.equals(dp.historyDisabled())) {
				hint.append(ToolSupport.HISTORY_DISABLED_HINT);
			}
			if ("ENUM".equals(dp.type())) {
				hint.append(hint.isEmpty() ? "" : " ")
					.append("ENUM values are numbers between minimum and maximum; the Historian has no texts for them.");
			}
			if (latest == null) {
				hint.append(hint.isEmpty() ? "" : " ").append("The archive contains no values for this data point.");
			}
			if (!hint.isEmpty()) {
				response.put("hint", hint.toString());
			}
			return response;
		});
	}

	private static Map<String, Object> metadata(DataPoint dp) {
		Map<String, Object> m = new LinkedHashMap<>();
		if (dp.id() != null) {
			ToolSupport.putIfPresent(m, "interfaceId", dp.id().interfaceId());
			ToolSupport.putIfPresent(m, "address", dp.id().address());
			ToolSupport.putIfPresent(m, "parameter", dp.id().identifier());
		}
		Attributes a = dp.attributes();
		if (a != null) {
			ToolSupport.putIfPresent(m, "room", a.room());
			ToolSupport.putIfPresent(m, "function", a.function());
			ToolSupport.putIfPresent(m, "comment", a.comment());
			ToolSupport.putIfPresent(m, "minimum", a.minimum());
			ToolSupport.putIfPresent(m, "maximum", a.maximum());
			ToolSupport.putIfPresent(m, "defaultValue", a.defaultValue());
			ToolSupport.putIfPresent(m, "paramSet", a.paramSet());
			ToolSupport.putIfPresent(m, "operations", a.operations());
			ToolSupport.putIfPresent(m, "flags", a.flags());
			ToolSupport.putIfPresent(m, "control", a.control());
			ToolSupport.putIfPresent(m, "tabOrder", a.tabOrder());
			ToolSupport.putIfPresent(m, "preprocType", a.preprocType());
			ToolSupport.putIfPresent(m, "preprocParam", a.preprocParam());
			if (a.custom() != null && !a.custom().isEmpty()) {
				m.put("custom", a.custom());
			}
		}
		m.put("continuous", Boolean.TRUE.equals(dp.continuous()));
		m.put("historyDisabled", Boolean.TRUE.equals(dp.historyDisabled()));
		m.put("historyHidden", Boolean.TRUE.equals(dp.historyHidden()));
		m.put("historyString", Boolean.TRUE.equals(dp.historyString()));
		ToolSupport.putIfPresent(m, "managementFlags", dp.managementFlags());
		return m;
	}

}
