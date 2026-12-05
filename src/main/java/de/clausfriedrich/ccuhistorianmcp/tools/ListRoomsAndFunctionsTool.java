package de.clausfriedrich.ccuhistorianmcp.tools;

import java.text.Collator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint;
import de.clausfriedrich.ccuhistorianmcp.historian.HistorianReader;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * MCP tool {@code list_rooms_and_functions}: all rooms and functions (Gewerke)
 * with the number of data points.
 */
public class ListRoomsAndFunctionsTool {

	public static final String NAME = "list_rooms_and_functions";

	private static final String INPUT_SCHEMA = """
			{
			  "type": "object",
			  "properties": {},
			  "additionalProperties": false
			}
			""";

	private static final String DESCRIPTION = """
			Lists all rooms and functions (Gewerke) used in the Historian, each with the number of data \
			points, plus how many data points have no room or no function. Use it to get an overview of the \
			installation or to find the exact room/function names for search_datapoints. Names are usually \
			German, as configured on the CCU. A data point can belong to several rooms or functions. \
			Read-only.""";

	private final HistorianReader historian;

	private final McpJsonMapper mcpJsonMapper;

	public ListRoomsAndFunctionsTool(HistorianReader historian, McpJsonMapper mcpJsonMapper) {
		this.historian = historian;
		this.mcpJsonMapper = mcpJsonMapper;
	}

	public SyncToolSpecification specification() {
		return SyncToolSpecification.builder()
			.tool(ToolSupport.tool(NAME, "List rooms and functions", DESCRIPTION, INPUT_SCHEMA, mcpJsonMapper))
			.callHandler((exchange, request) -> call(request))
			.build();
	}

	CallToolResult call(CallToolRequest request) {
		return ToolSupport.run(NAME, () -> {
			List<DataPoint> all = historian.getAllDataPoints();
			Collator collator = Collator.getInstance(Locale.GERMAN);
			Map<String, Integer> rooms = new TreeMap<>(collator);
			Map<String, Integer> functions = new TreeMap<>(collator);
			int withoutRoom = 0, withoutFunction = 0;
			for (DataPoint dp : all) {
				if (!count(rooms, dp.room())) {
					withoutRoom++;
				}
				if (!count(functions, dp.function())) {
					withoutFunction++;
				}
			}
			Map<String, Object> response = ToolSupport.response(null);
			response.put("totalDataPoints", all.size());
			response.put("rooms", toList(rooms));
			response.put("dataPointsWithoutRoom", withoutRoom);
			response.put("functions", toList(functions));
			response.put("dataPointsWithoutFunction", withoutFunction);
			return response;
		});
	}

	/** Counts each comma-separated name once; returns whether there was at least one. */
	private static boolean count(Map<String, Integer> counts, String names) {
		if (names == null || names.isBlank()) {
			return false;
		}
		boolean any = false;
		for (String name : names.split(",")) {
			String n = name.strip();
			if (!n.isEmpty()) {
				counts.merge(n, 1, Integer::sum);
				any = true;
			}
		}
		return any;
	}

	private static List<Map<String, Object>> toList(Map<String, Integer> counts) {
		List<Map<String, Object>> list = new ArrayList<>();
		counts.forEach((name, n) -> {
			Map<String, Object> entry = new LinkedHashMap<>();
			entry.put("name", name);
			entry.put("dataPoints", n);
			list.add(entry);
		});
		return list;
	}

}
