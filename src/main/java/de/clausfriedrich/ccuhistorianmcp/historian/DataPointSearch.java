package de.clausfriedrich.ccuhistorianmcp.historian;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Filters a data point list by search criteria. Pure logic without network
 * access, so that it is easy to test.
 * <p>
 * All comparisons are case-insensitive "contains" checks.
 */
public final class DataPointSearch {

	public static final int DEFAULT_LIMIT = 50;

	public static final int MAX_LIMIT = 500;

	private DataPointSearch() {
	}

	/**
	 * Search criteria. Every criterion is optional ({@code null} or blank = any);
	 * all criteria that are set must match.
	 *
	 * @param text     free text; every word must occur in display name, ISE name, room, function or comment
	 * @param room     part of the room name
	 * @param function part of the function
	 * @param device   part of the device/channel address or of the interface
	 * @param limit    maximum number of matches in the response
	 */
	public record Criteria(String text, String room, String function, String device, int limit) {

		public Criteria {
			if (limit <= 0) {
				limit = DEFAULT_LIMIT;
			}
			limit = Math.min(limit, MAX_LIMIT);
		}

	}

	/**
	 * @param totalMatches number of all matches
	 * @param dataPoints   matches, at most {@code limit}, sorted by Historian ID
	 */
	public record Result(int totalMatches, List<DataPoint> dataPoints) {

		public boolean truncated() {
			return dataPoints.size() < totalMatches;
		}

	}

	public static Result search(List<DataPoint> all, Criteria criteria) {
		List<String> terms = words(criteria.text());
		String room = normalize(criteria.room());
		String function = normalize(criteria.function());
		String device = normalize(criteria.device());

		List<DataPoint> matches = new ArrayList<>();
		for (DataPoint dp : all) {
			if (matchesAllTerms(dp, terms) //
					&& (room == null || contains(dp.room(), room)) //
					&& (function == null || contains(dp.function(), function)) //
					&& (device == null || matchesDevice(dp, device))) {
				matches.add(dp);
			}
		}
		matches.sort(Comparator.comparing(DataPoint::idx, Comparator.nullsLast(Comparator.naturalOrder())));
		List<DataPoint> limited = matches.subList(0, Math.min(criteria.limit(), matches.size()));
		return new Result(matches.size(), List.copyOf(limited));
	}

	private static boolean matchesAllTerms(DataPoint dp, List<String> terms) {
		if (terms.isEmpty()) {
			return true;
		}
		List<String> fields = Stream.of(dp.displayName(), dp.iseName(), dp.room(), dp.function(),
				dp.attributes() == null ? null : dp.attributes().comment()).toList();
		for (String term : terms) {
			if (!anyContains(fields, term)) {
				return false;
			}
		}
		return true;
	}

	private static boolean matchesDevice(DataPoint dp, String device) {
		if (dp.id() == null) {
			return false;
		}
		return contains(dp.id().address(), device) || contains(dp.id().interfaceId(), device);
	}

	private static boolean anyContains(List<String> values, String needle) {
		for (String value : values) {
			if (contains(value, needle)) {
				return true;
			}
		}
		return false;
	}

	private static boolean contains(String value, String needle) {
		return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
	}

	private static String normalize(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		return value.strip().toLowerCase(Locale.ROOT);
	}

	private static List<String> words(String text) {
		String normalized = normalize(text);
		if (normalized == null) {
			return List.of();
		}
		return List.of(normalized.split("\\s+"));
	}

}
