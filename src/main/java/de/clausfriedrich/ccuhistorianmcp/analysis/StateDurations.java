package de.clausfriedrich.ccuhistorianmcp.analysis;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

import de.clausfriedrich.ccuhistorianmcp.historian.Sample;

/**
 * How long a discrete data point (BOOL, ENUM, ALARM) was in which state, per
 * interval. Values arrive one after the other in time order.
 * <p>
 * A value holds until the next value. The state at the begin of the range is
 * the last value before it ({@code initialState}); without it, the time until
 * the first value counts as unknown. A change is counted for the state that is
 * entered, in the interval in which the change happens. A value equal to the
 * current state is not a change.
 */
public final class StateDurations implements Consumer<Sample> {

	/** Duration (ms) and number of changes into one state. */
	public record StateResult(double state, long durationMillis, int changes) {
	}

	/** States of one interval, sorted by state value. */
	public record Result(TimeRange interval, List<StateResult> states, long unknownMillis, int values) {
	}

	private final List<TimeRange> intervals;

	private final List<Map<Double, long[]>> perInterval = new ArrayList<>();

	private final long[] unknown;

	private final int[] valueCounts;

	private Double state;

	private long since;

	private int index;

	/**
	 * @param intervals    consecutive intervals in time order
	 * @param initialState state at the begin of the first interval, or {@code null} if unknown
	 */
	public StateDurations(List<TimeRange> intervals, Double initialState) {
		if (intervals.isEmpty()) {
			throw new IllegalArgumentException("at least one interval required");
		}
		this.intervals = List.copyOf(intervals);
		for (int i = 0; i < intervals.size(); i++) {
			perInterval.add(new TreeMap<>());
		}
		this.unknown = new long[intervals.size()];
		this.valueCounts = new int[intervals.size()];
		this.state = initialState;
		this.since = intervals.get(0).begin().toEpochMilli();
	}

	@Override
	public void accept(Sample sample) {
		Double value = sample.number();
		long ts = sample.timestamp();
		if (value == null || value.isNaN() || ts < since || ts >= rangeEnd()) {
			return;
		}
		advanceTo(ts);
		valueCounts[index]++;
		if (!value.equals(state)) {
			if (state != null) {
				entry(index, value)[1]++;
			}
			else {
				entry(index, value); // state becomes known; no change counted
			}
			state = value;
		}
	}

	/** Results of all intervals (call after the last value). */
	public List<Result> results() {
		advanceTo(rangeEnd());
		List<Result> results = new ArrayList<>();
		for (int i = 0; i < intervals.size(); i++) {
			List<StateResult> states = new ArrayList<>();
			for (Map.Entry<Double, long[]> e : perInterval.get(i).entrySet()) {
				states.add(new StateResult(e.getKey(), e.getValue()[0], (int) e.getValue()[1]));
			}
			results.add(new Result(intervals.get(i), states, unknown[i], valueCounts[i]));
		}
		return results;
	}

	private long rangeEnd() {
		return intervals.get(intervals.size() - 1).end().toEpochMilli();
	}

	/** Adds the time from {@code since} to {@code ts} to the current state, split over the intervals. */
	private void advanceTo(long ts) {
		while (since < ts) {
			long intervalEnd = intervals.get(index).end().toEpochMilli();
			long segmentEnd = Math.min(ts, intervalEnd);
			long duration = segmentEnd - since;
			if (state == null) {
				unknown[index] += duration;
			}
			else {
				entry(index, state)[0] += duration;
			}
			since = segmentEnd;
			if (since >= intervalEnd && index < intervals.size() - 1) {
				index++;
			}
			else if (since >= intervalEnd) {
				break;
			}
		}
	}

	/** {duration, changes} of a state in an interval. */
	private long[] entry(int interval, double value) {
		return perInterval.get(interval).computeIfAbsent(value, v -> new long[2]);
	}

}
