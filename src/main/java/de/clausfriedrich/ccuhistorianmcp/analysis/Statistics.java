package de.clausfriedrich.ccuhistorianmcp.analysis;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import de.clausfriedrich.ccuhistorianmcp.historian.Sample;

/**
 * Statistics per interval, computed from raw values that arrive one after the
 * other in time order (so that long ranges need not be held in memory).
 * <p>
 * Only values inside an interval are used; nothing is interpolated. An interval
 * without values has {@code count = 0} and no other figures.
 * <p>
 * Mean:
 * <ul>
 * <li>{@code continuous=true}: time-weighted with straight lines between neighbouring values
 * (trapezoid rule), from the first to the last value in the interval</li>
 * <li>{@code continuous=false}: time-weighted with each value held until the next one,
 * the last value until the end of the interval</li>
 * <li>with a single value (or all values at the same time) the mean is the last value</li>
 * </ul>
 */
public final class Statistics implements Consumer<Sample> {

	/** Result of one interval; all figures except {@code count} are {@code null} if {@code count == 0}. */
	public record Result(TimeRange interval, long count, Double min, Long minTime, Double max, Long maxTime,
			Double mean, Double first, Long firstTime, Double last, Long lastTime) {
	}

	public static final String MEAN_LINEAR = "time-weighted, linear between values";

	public static final String MEAN_STEP = "time-weighted, each value held until the next";

	private final List<TimeRange> intervals;

	private final boolean continuous;

	private final List<Result> results = new ArrayList<>();

	private int index;

	private Accumulator current;

	/**
	 * @param intervals  consecutive intervals in time order
	 * @param continuous whether the data point is continuous (see class description)
	 */
	public Statistics(List<TimeRange> intervals, boolean continuous) {
		this.intervals = List.copyOf(intervals);
		this.continuous = continuous;
	}

	public String meanMethod() {
		return continuous ? MEAN_LINEAR : MEAN_STEP;
	}

	/** Takes the next value; values must arrive in time order. Values outside all intervals are ignored. */
	@Override
	public void accept(Sample sample) {
		Double value = sample.number();
		if (value == null || value.isNaN()) {
			return;
		}
		long ts = sample.timestamp();
		while (index < intervals.size() && ts >= intervals.get(index).end().toEpochMilli()) {
			closeCurrent();
		}
		if (index >= intervals.size() || !intervals.get(index).contains(ts)) {
			return;
		}
		if (current == null) {
			current = new Accumulator(intervals.get(index));
		}
		current.add(ts, value);
	}

	/** Results of all intervals (call after the last value). */
	public List<Result> results() {
		while (index < intervals.size()) {
			closeCurrent();
		}
		return List.copyOf(results);
	}

	private void closeCurrent() {
		TimeRange interval = intervals.get(index);
		results.add(current == null ? new Result(interval, 0, null, null, null, null, null, null, null, null, null)
				: current.result());
		current = null;
		index++;
	}

	private final class Accumulator {

		private final TimeRange interval;

		private long count;

		private double min, max, first, last;

		private long minTime, maxTime, firstTime, lastTime;

		/** Integral of value over time in value * ms. */
		private double integral;

		Accumulator(TimeRange interval) {
			this.interval = interval;
		}

		void add(long ts, double value) {
			if (count == 0) {
				min = max = first = value;
				minTime = maxTime = firstTime = ts;
			}
			else {
				long dt = ts - lastTime;
				integral += continuous ? (last + value) / 2.0 * dt : last * dt;
				if (value < min) {
					min = value;
					minTime = ts;
				}
				if (value > max) {
					max = value;
					maxTime = ts;
				}
			}
			last = value;
			lastTime = ts;
			count++;
		}

		Result result() {
			double area = integral;
			long weightEnd = lastTime;
			if (!continuous) {
				// hold the last value until the end of the interval
				long end = interval.end().toEpochMilli();
				area += last * (end - lastTime);
				weightEnd = end;
			}
			long duration = weightEnd - firstTime;
			double mean = duration > 0 ? area / duration : last;
			return new Result(interval, count, min, minTime, max, maxTime, mean, first, firstTime, last, lastTime);
		}

	}

}
