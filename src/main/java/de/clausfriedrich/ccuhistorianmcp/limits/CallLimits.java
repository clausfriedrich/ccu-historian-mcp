package de.clausfriedrich.ccuhistorianmcp.limits;

import java.time.Duration;
import java.time.Instant;

import de.clausfriedrich.ccuhistorianmcp.analysis.TimeRange;
import de.clausfriedrich.ccuhistorianmcp.analysis.TimeSpec;

/**
 * Limits of the tool call that runs in the current thread, set by {@link CallLimiter}. The code
 * that reads data asks {@link #current()}; outside of a {@link CallLimiter} (tests of single
 * classes) nothing is limited.
 */
public final class CallLimits {

	static final ScopedValue<CallLimits> CURRENT = ScopedValue.newInstance();

	private static final CallLimits UNLIMITED = new CallLimits(null, 0);

	/** {@code null}: unlimited */
	private final Limits limits;

	private final long deadlineNanos;

	/** @param deadlineNanos end of the call as {@link System#nanoTime()} */
	CallLimits(Limits limits, long deadlineNanos) {
		this.limits = limits;
		this.deadlineNanos = deadlineNanos;
	}

	public static CallLimits current() {
		return CURRENT.orElse(UNLIMITED);
	}

	/**
	 * Time left for the call, but at most {@code atMost}.
	 *
	 * @throws CallTimeoutException if the time is used up
	 */
	public Duration remaining(Duration atMost) {
		if (limits == null) {
			return atMost;
		}
		Duration left = Duration.ofNanos(deadlineNanos - System.nanoTime());
		if (!left.isPositive()) {
			throw timeout();
		}
		return left.compareTo(atMost) < 0 ? left : atMost;
	}

	/** @throws CallTimeoutException if the time of the call is used up */
	public void checkTime() {
		remaining(Duration.ZERO);
	}

	private CallTimeoutException timeout() {
		return new CallTimeoutException("The call took longer than " + limits.callDuration().toSeconds()
				+ " seconds and was stopped. Use a shorter range or fewer IDs, or try again later.");
	}

	/**
	 * Days are calendar days in local time, so that a year with clock changes counts like any other.
	 *
	 * @throws IllegalArgumentException if the range is longer than allowed
	 */
	public TimeRange checkRange(TimeRange range) {
		if (limits != null) {
			Instant latestEnd = range.begin().atZone(TimeSpec.ZONE).plusDays(limits.rangeDays()).toInstant();
			if (range.end().isAfter(latestEnd)) {
				throw new IllegalArgumentException("The range from " + TimeSpec.format(range.begin()) + " to "
						+ TimeSpec.format(range.end()) + " is too long: at most " + limits.rangeDays()
						+ " days per call. Split it into several calls.");
			}
		}
		return range;
	}

}
