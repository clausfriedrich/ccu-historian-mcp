package de.clausfriedrich.ccuhistorianmcp.tools;

import java.util.List;
import java.util.Map;

import de.clausfriedrich.ccuhistorianmcp.analysis.IntervalSpec;
import de.clausfriedrich.ccuhistorianmcp.analysis.TimeRange;

/**
 * Optional parameter {@code interval} of the evaluating tools.
 */
final class Intervals {

	private Intervals() {
	}

	/**
	 * Without interval text: the whole range as one interval. The limit
	 * {@link ToolSupport#MAX_INTERVALS} applies to all IDs together.
	 */
	static List<TimeRange> of(String intervalText, TimeRange range, int idCount) {
		if (intervalText == null || intervalText.isBlank()) {
			return List.of(range);
		}
		int maxPerId = Math.max(1, ToolSupport.MAX_INTERVALS / Math.max(1, idCount));
		return IntervalSpec.parse(intervalText).split(range, maxPerId);
	}

	static void put(Map<String, Object> response, String intervalText, List<TimeRange> intervals) {
		if (intervalText != null && !intervalText.isBlank()) {
			response.put("interval", IntervalSpec.parse(intervalText).toString());
			response.put("intervalCount", intervals.size());
		}
	}

}
