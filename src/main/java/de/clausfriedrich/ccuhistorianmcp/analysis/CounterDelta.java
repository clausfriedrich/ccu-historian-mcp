package de.clausfriedrich.ccuhistorianmcp.analysis;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import de.clausfriedrich.ccuhistorianmcp.historian.Sample;

/**
 * Consumption from a meter reading (e.g. energy counter in Wh) per interval.
 * Values arrive one after the other in time order.
 * <p>
 * The increase between two neighbouring values counts for the interval of the
 * later value. The reference for the first value is the last value before the
 * range ({@code baseline}); without it, counting starts at the first value in
 * the range. A drop of the reading is handled like this:
 * <ul>
 * <li>to less than half of the previous value and the previous value was at least 90 % of the
 * counter maximum: <b>overflow</b>, the counter wrapped around at the maximum; increase =
 * maximum - previous + current</li>
 * <li>to less than half of the previous value otherwise: <b>reset</b> (e.g. after a power
 * failure), the counter restarted at 0; increase = current</li>
 * <li>a smaller drop: <b>ignored</b> as a glitch; counting continues from the previous value</li>
 * </ul>
 */
public final class CounterDelta implements Consumer<Sample> {

	/** Share of the counter maximum above which a drop counts as overflow. */
	static final double OVERFLOW_THRESHOLD = 0.9;

	/** A drop to below this share of the previous value is an overflow or reset. */
	static final double RESET_THRESHOLD = 0.5;

	public record Result(TimeRange interval, double delta, int values, int overflows, int resets,
			int ignoredDrops) {
	}

	private final List<TimeRange> intervals;

	private final Double maximum;

	private final double[] delta;

	private final int[] values, overflows, resets, ignoredDrops;

	private Double previous;

	private Sample firstSample, lastSample;

	private int index;

	/**
	 * @param intervals consecutive intervals in time order
	 * @param baseline  last value before the range, or {@code null}
	 * @param maximum   counter maximum (attribute {@code maximum}), or {@code null} if unknown
	 */
	public CounterDelta(List<TimeRange> intervals, Sample baseline, Double maximum) {
		this.intervals = List.copyOf(intervals);
		this.maximum = maximum != null && maximum > 0 ? maximum : null;
		int n = intervals.size();
		delta = new double[n];
		values = new int[n];
		overflows = new int[n];
		resets = new int[n];
		ignoredDrops = new int[n];
		previous = baseline == null ? null : baseline.number();
	}

	@Override
	public void accept(Sample sample) {
		Double value = sample.number();
		long ts = sample.timestamp();
		if (value == null || value.isNaN()) {
			return;
		}
		while (index < intervals.size() && ts >= intervals.get(index).end().toEpochMilli()) {
			index++;
		}
		if (index >= intervals.size() || !intervals.get(index).contains(ts)) {
			return;
		}
		values[index]++;
		if (firstSample == null) {
			firstSample = sample;
		}
		lastSample = sample;
		if (previous == null) {
			previous = value;
			return;
		}
		double diff = value - previous;
		if (diff >= 0) {
			delta[index] += diff;
			previous = value;
		}
		else if (value < previous * RESET_THRESHOLD) {
			if (maximum != null && previous >= maximum * OVERFLOW_THRESHOLD) {
				delta[index] += (maximum - previous) + value;
				overflows[index]++;
			}
			else {
				delta[index] += value;
				resets[index]++;
			}
			previous = value;
		}
		else {
			ignoredDrops[index]++;
		}
	}

	public List<Result> results() {
		List<Result> results = new ArrayList<>();
		for (int i = 0; i < intervals.size(); i++) {
			results.add(new Result(intervals.get(i), delta[i], values[i], overflows[i], resets[i], ignoredDrops[i]));
		}
		return results;
	}

	/** First value inside the range, or {@code null}. */
	public Sample firstSample() {
		return firstSample;
	}

	/** Last value inside the range, or {@code null}. */
	public Sample lastSample() {
		return lastSample;
	}

}
