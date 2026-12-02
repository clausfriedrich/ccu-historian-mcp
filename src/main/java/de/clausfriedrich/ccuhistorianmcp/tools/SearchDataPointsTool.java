package de.clausfriedrich.ccuhistorianmcp.tools;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPointSearch;
import de.clausfriedrich.ccuhistorianmcp.historian.HistorianException;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import tools.jackson.databind.json.JsonMapper;

/**
 * MCP tool {@code search_datapoints}: finds data points by name, room,
 * function or device. The result contains the Historian ID that later tools
 * (time series, statistics, ...) take as input.
 */
public class SearchDataPointsTool {

	public static final String NAME = "search_datapoints";

	private static final Logger log = LoggerFactory.getLogger(SearchDataPointsTool.class);

	/** Input schema in JSON Schema format; all fields are optional. */
	private static final String INPUT_SCHEMA = """
			{
			  "type": "object",
			  "properties": {
			    "text": {
			      "type": "string",
			      "description": "Free text. Every word must occur in display name, ISE name, room, function or comment (case-insensitive). Example: 'Temperatur Bad'."
			    },
			    "room": {
			      "type": "string",
			      "description": "Part of the room name, e.g. 'Wohnzimmer'."
			    },
			    "function": {
			      "type": "string",
			      "description": "Part of the function (Gewerk), e.g. 'Heizung'."
			    },
			    "device": {
			      "type": "string",
			      "description": "Part of the device/channel address (e.g. '000A1B2C3D4E5F') or of the interface (e.g. 'HmIP-RF', 'SysVar')."
			    },
			    "limit": {
			      "type": "integer",
			      "minimum": 1,
			      "maximum": 500,
			      "description": "Maximum number of matches (default 50)."
			    }
			  },
			  "additionalProperties": false
			}
			""";

	private static final String DESCRIPTION = """
			Searches data points in the CCU-Historian (HomeMatic archive) by name, room, function or device. \
			Returns for each match the Historian ID ('id'), ISE name, display name, room, function, unit and type. \
			Several rooms or functions are comma-separated in one text. \
			Many data points have no room; then searching by name ('text') works better. \
			Room, function and display names are usually German, as configured on the CCU. \
			Without criteria, the first data points are returned; 'totalMatches' gives the total count. \
			Read-only.""";

	private final Supplier<List<DataPoint>> dataPoints;

	private final McpJsonMapper mcpJsonMapper;

	private final JsonMapper json = JsonMapper.builder().build();

	/**
	 * @param dataPoints    supplies the current data point list (in the application: {@code historianClient::getAllDataPoints})
	 * @param mcpJsonMapper JSON mapper of the SDK, needed to parse the schema
	 */
	public SearchDataPointsTool(Supplier<List<DataPoint>> dataPoints, McpJsonMapper mcpJsonMapper) {
		this.dataPoints = dataPoints;
		this.mcpJsonMapper = mcpJsonMapper;
	}

	/** Tool description and call logic in the form the SDK expects. */
	public SyncToolSpecification specification() {
		Tool tool = Tool.builder(NAME, mcpJsonMapper, INPUT_SCHEMA)
			.title("Search data points")
			.description(DESCRIPTION)
			.annotations(ToolAnnotations.builder()
				.readOnlyHint(true)
				.destructiveHint(false)
				.idempotentHint(true)
				.openWorldHint(false)
				.build())
			.build();
		return SyncToolSpecification.builder().tool(tool).callHandler((exchange, request) -> call(request)).build();
	}

	CallToolResult call(CallToolRequest request) {
		Map<String, Object> args = request.arguments() == null ? Map.of() : request.arguments();
		DataPointSearch.Criteria criteria = new DataPointSearch.Criteria(string(args, "text"), string(args, "room"),
				string(args, "function"), string(args, "device"), integer(args, "limit"));
		try {
			DataPointSearch.Result result = DataPointSearch.search(dataPoints.get(), criteria);
			return CallToolResult.builder().addTextContent(json.writeValueAsString(toResponse(result))).build();
		}
		catch (HistorianException e) {
			// Return the failure as a tool result (not as a protocol error), so that Claude sees the message.
			log.warn("{} failed: {}", NAME, e.getMessage());
			return CallToolResult.builder().isError(true).addTextContent(e.getMessage()).build();
		}
	}

	private static Map<String, Object> toResponse(DataPointSearch.Result result) {
		List<Map<String, Object>> items = new ArrayList<>();
		for (DataPoint dp : result.dataPoints()) {
			items.add(toItem(dp));
		}
		Map<String, Object> response = new LinkedHashMap<>();
		response.put("totalMatches", result.totalMatches());
		response.put("returned", items.size());
		if (result.truncated()) {
			response.put("hint", "There are more matches. Narrow the search or increase 'limit'.");
		}
		response.put("dataPoints", items);
		return response;
	}

	/** Compact representation; empty fields are left out to keep the response small. */
	private static Map<String, Object> toItem(DataPoint dp) {
		Map<String, Object> item = new LinkedHashMap<>();
		putIfPresent(item, "id", dp.idx());
		putIfPresent(item, "iseName", dp.iseName());
		putIfPresent(item, "displayName", dp.displayName());
		putIfPresent(item, "room", dp.room());
		putIfPresent(item, "function", dp.function());
		if (dp.attributes() != null) {
			putIfPresent(item, "unit", dp.attributes().unit());
			putIfPresent(item, "type", dp.attributes().type());
			putIfPresent(item, "minimum", dp.attributes().minimum());
			putIfPresent(item, "maximum", dp.attributes().maximum());
		}
		putIfPresent(item, "continuous", dp.continuous());
		if (Boolean.TRUE.equals(dp.historyDisabled())) {
			item.put("historyDisabled", true);
		}
		if (Boolean.TRUE.equals(dp.historyHidden())) {
			item.put("historyHidden", true);
		}
		return item;
	}

	private static void putIfPresent(Map<String, Object> map, String key, Object value) {
		if (value != null && !(value instanceof String s && s.isBlank())) {
			map.put(key, value);
		}
	}

	private static String string(Map<String, Object> args, String key) {
		Object value = args.get(key);
		return value == null ? null : value.toString();
	}

	/** The SDK validates the arguments against the input schema first, so only a number or nothing arrives here. */
	private static int integer(Map<String, Object> args, String key) {
		return args.get(key) instanceof Number number ? number.intValue() : 0; // 0 = default
	}

}
