package de.clausfriedrich.ccuhistorianmcp.limits;

import java.time.Duration;
import java.util.Map;

/**
 * Limits that protect the server and the Historian from overload, read from environment variables:
 * <ul>
 * <li>{@code MCP_MAX_RANGE_DAYS}: longest time range of one tool call in calendar days,
 * default {@value #DEFAULT_RANGE_DAYS} (a leap year)</li>
 * <li>{@code MCP_MAX_CONCURRENT_CALLS}: tool calls that run at the same time, default
 * {@value #DEFAULT_CONCURRENT_CALLS}; further calls wait</li>
 * <li>{@code MCP_MAX_CALL_SECONDS}: longest duration of one tool call including the waiting time,
 * default {@value #DEFAULT_CALL_SECONDS}</li>
 * <li>{@code MCP_MAX_REQUESTS_PER_MINUTE}: HTTP requests to the MCP endpoint per minute, default
 * {@value #DEFAULT_REQUESTS_PER_MINUTE} (unused for STDIO)</li>
 * </ul>
 */
public record Limits(int rangeDays, int concurrentCalls, Duration callDuration, int requestsPerMinute) {

	public static final String ENV_RANGE_DAYS = "MCP_MAX_RANGE_DAYS";
	public static final String ENV_CONCURRENT_CALLS = "MCP_MAX_CONCURRENT_CALLS";
	public static final String ENV_CALL_SECONDS = "MCP_MAX_CALL_SECONDS";
	public static final String ENV_REQUESTS_PER_MINUTE = "MCP_MAX_REQUESTS_PER_MINUTE";

	public static final int DEFAULT_RANGE_DAYS = 366;
	public static final int DEFAULT_CONCURRENT_CALLS = 2;
	public static final int DEFAULT_CALL_SECONDS = 60;
	public static final int DEFAULT_REQUESTS_PER_MINUTE = 60;

	public static final Limits DEFAULTS = fromEnvironment(Map.of());

	/**
	 * Reads the limits from the given environment variables.
	 *
	 * @throws IllegalArgumentException if a value is not a whole number in the allowed range
	 */
	public static Limits fromEnvironment(Map<String, String> env) {
		return new Limits(number(env, ENV_RANGE_DAYS, DEFAULT_RANGE_DAYS, 36_500),
				number(env, ENV_CONCURRENT_CALLS, DEFAULT_CONCURRENT_CALLS, 100),
				Duration.ofSeconds(number(env, ENV_CALL_SECONDS, DEFAULT_CALL_SECONDS, 3600)),
				number(env, ENV_REQUESTS_PER_MINUTE, DEFAULT_REQUESTS_PER_MINUTE, 10_000));
	}

	private static int number(Map<String, String> env, String name, int defaultValue, int max) {
		String value = env.get(name);
		if (value == null || value.isBlank()) {
			return defaultValue;
		}
		int number;
		try {
			number = Integer.parseInt(value.strip());
		}
		catch (NumberFormatException e) {
			throw new IllegalArgumentException(name + " must be a whole number, not '" + value.strip() + "'.");
		}
		if (number < 1 || number > max) {
			throw new IllegalArgumentException(name + " must be between 1 and " + max + ".");
		}
		return number;
	}

}
