package de.clausfriedrich.ccuhistorianmcp.tools;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import de.clausfriedrich.ccuhistorianmcp.analysis.TimeRange;
import de.clausfriedrich.ccuhistorianmcp.analysis.TimeSpec;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint;
import de.clausfriedrich.ccuhistorianmcp.historian.HistorianException;
import de.clausfriedrich.ccuhistorianmcp.historian.HistorianReader;
import de.clausfriedrich.ccuhistorianmcp.historian.Sample;
import de.clausfriedrich.ccuhistorianmcp.limits.CallLimits;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import tools.jackson.databind.json.JsonMapper;

/**
 * Shared helpers of the tools: arguments, error results, data point lookup,
 * response building blocks and chunked reading of raw values.
 */
final class ToolSupport {

	private static final Logger log = LoggerFactory.getLogger(ToolSupport.class);

	/** Most data points per call for tools that take a list of IDs. */
	static final int MAX_IDS = 20;

	/** Most intervals per call (number of IDs times intervals per ID). */
	static final int MAX_INTERVALS = 1000;

	/** Most raw values read from the Historian per call; protects memory and response time. */
	static final long MAX_RAW_VALUES = 2_000_000;

	/** Raw values are requested from the Historian in pieces of this length. */
	static final Duration CHUNK = Duration.ofDays(7);

	/** Look-back windows when searching for the last value before a time. */
	private static final List<Duration> LOOK_BACK = List.of(Duration.ofHours(1), Duration.ofDays(1),
			Duration.ofDays(7), Duration.ofDays(31));

	private static final JsonMapper JSON = JsonMapper.builder().build();

	/** Invalid input of the caller; the message is passed on to Claude as is. */
	static final class ToolInputException extends RuntimeException {

		private static final long serialVersionUID = 1L;

		ToolInputException(String message) {
			super(message);
		}

	}

	private ToolSupport() {
	}

	// --- tool definition and execution ---

	static Tool tool(String name, String title, String description, String inputSchema, McpJsonMapper mapper) {
		return Tool.builder(name, mapper, inputSchema)
			.title(title)
			.description(description)
			.annotations(ToolAnnotations.builder()
				.readOnlyHint(true)
				.destructiveHint(false)
				.idempotentHint(true)
				.openWorldHint(false)
				.build())
			.build();
	}

	/**
	 * Runs the tool logic and turns the response into JSON text. Input errors and
	 * Historian failures become a tool result with {@code isError} (not a protocol
	 * error), so that Claude sees the message.
	 */
	static CallToolResult run(String toolName, Supplier<Map<String, Object>> logic) {
		try {
			return CallToolResult.builder().addTextContent(JSON.writeValueAsString(logic.get())).build();
		}
		catch (ToolInputException | IllegalArgumentException e) {
			log.info("{}: {}", toolName, e.getMessage());
			return error(e.getMessage());
		}
		catch (HistorianException e) {
			log.warn("{} failed: {}", toolName, e.getMessage());
			return error(e.getMessage());
		}
	}

	static CallToolResult error(String message) {
		return CallToolResult.builder().isError(true).addTextContent(message).build();
	}

	// --- arguments ---

	static Map<String, Object> args(CallToolRequest request) {
		return request.arguments() == null ? Map.of() : request.arguments();
	}

	static String string(Map<String, Object> args, String key) {
		Object value = args.get(key);
		return value == null ? null : value.toString();
	}

	static String requiredString(Map<String, Object> args, String key) {
		String value = string(args, key);
		if (value == null || value.isBlank()) {
			throw new ToolInputException("Parameter '" + key + "' is required.");
		}
		return value;
	}

	/** Integer or {@code defaultValue}; the SDK has already checked the type against the schema. */
	static int integer(Map<String, Object> args, String key, int defaultValue) {
		Object value = args.get(key);
		if (value instanceof Number n) {
			return n.intValue();
		}
		if (value instanceof String s && !s.isBlank()) {
			try {
				return Integer.parseInt(s.strip());
			}
			catch (NumberFormatException e) {
				throw new ToolInputException("Parameter '" + key + "' must be a whole number, not '" + s + "'.");
			}
		}
		return defaultValue;
	}

	static boolean bool(Map<String, Object> args, String key) {
		Object value = args.get(key);
		return value instanceof Boolean b ? b : value != null && Boolean.parseBoolean(value.toString());
	}

	static long id(Map<String, Object> args, String key) {
		Object value = args.get(key);
		if (value == null) {
			throw new ToolInputException("Parameter '" + key + "' (Historian ID) is required.");
		}
		return toId(value, key);
	}

	/** List of IDs without duplicates, at least 1, at most {@link #MAX_IDS}. */
	static List<Long> ids(Map<String, Object> args, String key) {
		Object value = args.get(key);
		Set<Long> ids = new LinkedHashSet<>();
		if (value instanceof Collection<?> list) {
			for (Object item : list) {
				ids.add(toId(item, key));
			}
		}
		else if (value != null) {
			ids.add(toId(value, key));
		}
		if (ids.isEmpty()) {
			throw new ToolInputException("Parameter '" + key + "' needs at least one Historian ID.");
		}
		if (ids.size() > MAX_IDS) {
			throw new ToolInputException("At most " + MAX_IDS + " IDs per call (got " + ids.size() + ").");
		}
		return List.copyOf(ids);
	}

	private static long toId(Object value, String key) {
		if (value instanceof Number n) {
			return n.longValue();
		}
		try {
			return Long.parseLong(value.toString().strip());
		}
		catch (NumberFormatException e) {
			throw new ToolInputException("Parameter '" + key + "' must contain Historian IDs (numbers), not '" + value
					+ "'. Use search_datapoints to find the ID.");
		}
	}

	static TimeRange range(Map<String, Object> args, Instant now) {
		return CallLimits.current()
			.checkRange(TimeSpec.parseRange(requiredString(args, "begin"), string(args, "end"), now));
	}

	/**
	 * Range for the given IDs. The end may lie in the future only if every ID allows it
	 * (computed astronomy data points); otherwise it is capped at now as usual.
	 */
	static TimeRange range(Map<String, Object> args, Instant now, HistorianReader historian, Collection<Long> ids) {
		return range(requiredString(args, "begin"), string(args, "end"), now, historian, ids);
	}

	static TimeRange range(String begin, String end, Instant now, HistorianReader historian, Collection<Long> ids) {
		return CallLimits.current()
			.checkRange(TimeSpec.parseRange(begin, end, now, latestEnd(now, historian, ids)));
	}

	private static Instant latestEnd(Instant now, HistorianReader historian, Collection<Long> ids) {
		Instant latest = null;
		for (long id : ids) {
			Instant end = historian.latestEnd(id, now);
			if (latest == null || end.isBefore(latest)) {
				latest = end;
			}
		}
		return latest == null || latest.isBefore(now) ? now : latest;
	}

	// --- data points ---

	static Map<Long, DataPoint> dataPointsById(HistorianReader historian) {
		Map<Long, DataPoint> byId = new LinkedHashMap<>();
		for (DataPoint dp : historian.getAllDataPoints()) {
			if (dp.idx() != null) {
				byId.put(dp.idx(), dp);
			}
		}
		return byId;
	}

	static DataPoint require(Map<Long, DataPoint> byId, long id) {
		DataPoint dp = byId.get(id);
		if (dp == null) {
			throw new ToolInputException(
					"Unknown data point ID " + id + ". Use search_datapoints to find the Historian ID.");
		}
		return dp;
	}

	/** Entry of a multi-ID result for an unknown ID. */
	static Map<String, Object> unknownEntry(long id) {
		Map<String, Object> entry = new LinkedHashMap<>();
		entry.put("id", id);
		entry.put("error", "Unknown data point ID " + id + ". Use search_datapoints to find the Historian ID.");
		return entry;
	}

	/** Entry of a multi-ID result that failed for a known data point. */
	static Map<String, Object> errorEntry(DataPoint dp, String message) {
		Map<String, Object> entry = header(dp);
		entry.put("error", message);
		return entry;
	}

	/** Identification of a data point at the top of every result. */
	static Map<String, Object> header(DataPoint dp) {
		Map<String, Object> header = new LinkedHashMap<>();
		header.put("id", dp.idx());
		putIfPresent(header, "displayName", dp.displayName());
		putIfPresent(header, "iseName", dp.iseName());
		putIfPresent(header, "unit", dp.unit());
		putIfPresent(header, "type", dp.type());
		if (dp.isComputed()) {
			header.put("computed", true);
		}
		return header;
	}

	static void requireNumeric(DataPoint dp, String toolName) {
		if (!dp.isNumeric()) {
			throw new ToolInputException(name(dp) + " stores text values; " + toolName + " needs numeric values. "
					+ "Use get_timeseries or get_latest_values instead.");
		}
	}

	/** "data point 30 (Aussen)" */
	static String name(DataPoint dp) {
		return "Data point " + dp.idx() + (dp.displayName() == null ? "" : " (" + dp.displayName() + ")");
	}

	/** Message when a range contains no values, with the last value and a hint on disabled recording. */
	static String noDataMessage(DataPoint dp, TimeRange range, Sample latest) {
		if (dp.isComputed()) {
			// only states can have no values in a range: they consist of their changes
			return name(dp) + " does not change between " + TimeSpec.format(range.begin()) + " and "
					+ TimeSpec.format(range.end()) + " (e.g. no rise or set in this range). "
					+ "Use get_state_durations to see the state in the range, or a longer range.";
		}
		StringBuilder sb = new StringBuilder();
		sb.append(name(dp)).append(" has no values between ").append(TimeSpec.format(range.begin())).append(" and ")
			.append(TimeSpec.format(range.end())).append('.');
		if (latest == null) {
			sb.append(" The archive contains no values for it at all.");
		}
		else {
			sb.append(" Last value: ").append(display(latest.value())).append(" at ")
				.append(TimeSpec.format(latest.timestamp())).append('.');
		}
		if (Boolean.TRUE.equals(dp.historyDisabled())) {
			sb.append(' ').append(HISTORY_DISABLED_HINT);
		}
		return sb.toString();
	}

	static final String HISTORY_DISABLED_HINT = "Recording is switched off for this data point (historyDisabled): "
			+ "the Historian stores no new values, older values stay readable.";

	// --- reading raw values ---

	/** Counts raw values over all reads of one tool call and enforces {@link #MAX_RAW_VALUES}. */
	static final class Budget {

		private long used;

		void use(int count) {
			used += count;
			if (used > MAX_RAW_VALUES) {
				throw new ToolInputException("Too much data: more than " + MAX_RAW_VALUES
						+ " raw values would have to be read. Use a shorter range or fewer IDs.");
			}
		}

	}

	/**
	 * Reads the raw values of the range in pieces of {@link #CHUNK} and passes them
	 * on in time order.
	 *
	 * @return number of values
	 */
	static long forEachSample(HistorianReader historian, long id, TimeRange range, Budget budget,
			Consumer<Sample> consumer) {
		long count = 0;
		Instant begin = range.begin();
		while (begin.isBefore(range.end())) {
			// the Historian client checks the time itself, computed data points do not
			CallLimits.current().checkTime();
			Instant end = begin.plus(CHUNK);
			if (end.isAfter(range.end())) {
				end = range.end();
			}
			List<Sample> chunk = historian.getRawSamples(id, begin, end);
			budget.use(chunk.size());
			for (Sample sample : chunk) {
				consumer.accept(sample);
			}
			count += chunk.size();
			begin = end;
		}
		return count;
	}

	/** Last raw value before {@code at}, searched up to 31 days back. */
	static Optional<Sample> lastSampleBefore(HistorianReader historian, long id, Instant at, Budget budget) {
		Instant end = at;
		for (Duration lookBack : LOOK_BACK) {
			Instant begin = at.minus(lookBack);
			List<Sample> samples = historian.getRawSamples(id, begin, end);
			budget.use(samples.size());
			if (!samples.isEmpty()) {
				return Optional.of(samples.get(samples.size() - 1));
			}
			end = begin;
		}
		return Optional.empty();
	}

	// --- values ---

	/** 1.0 becomes 1, other numbers stay; text stays text. */
	static Object display(Object value) {
		if (value instanceof Double d) {
			return plain(d);
		}
		return value;
	}

	static Object plain(double value) {
		if (value == Math.rint(value) && Math.abs(value) < 1e15) {
			return (long) value;
		}
		return value;
	}

	/** Rounds computed figures (means, sums) to 4 decimal places. */
	static Object rounded(double value) {
		if (Double.isNaN(value) || Double.isInfinite(value)) {
			return null;
		}
		return plain(Math.round(value * 10000.0) / 10000.0);
	}

	/** Readable text for BOOL/ALARM states. */
	static String stateLabel(DataPoint dp, double value) {
		String type = dp.type();
		if ("BOOL".equals(type) || "ALARM".equals(type)) {
			return value == 0.0 ? "false" : value == 1.0 ? "true" : null;
		}
		return null;
	}

	static Map<String, Object> rangeJson(TimeRange range) {
		Map<String, Object> json = new LinkedHashMap<>();
		json.put("begin", TimeSpec.format(range.begin()));
		json.put("end", TimeSpec.format(range.end()));
		return json;
	}

	static Map<String, Object> response(TimeRange range) {
		Map<String, Object> response = new LinkedHashMap<>();
		response.put("timeZone", TimeSpec.ZONE.getId());
		if (range != null) {
			response.put("range", rangeJson(range));
		}
		return response;
	}

	static void putIfPresent(Map<String, Object> map, String key, Object value) {
		if (value != null && !(value instanceof String s && s.isBlank())) {
			map.put(key, value);
		}
	}

	/**
	 * Entries of a multi-ID result: if every entry failed, the whole call is an
	 * error (with all messages); otherwise failed entries carry an "error" field.
	 */
	static void failIfAllFailed(List<Map<String, Object>> entries) {
		List<String> errors = new ArrayList<>();
		for (Map<String, Object> entry : entries) {
			if (entry.get("error") instanceof String message) {
				errors.add(message);
			}
			else {
				return;
			}
		}
		throw new ToolInputException(String.join(" ", errors));
	}

}
