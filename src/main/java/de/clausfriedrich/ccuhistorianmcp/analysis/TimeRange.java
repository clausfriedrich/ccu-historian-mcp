package de.clausfriedrich.ccuhistorianmcp.analysis;

import java.time.Duration;
import java.time.Instant;

/**
 * Time range {@code begin <= t < end}.
 */
public record TimeRange(Instant begin, Instant end) {

	public TimeRange {
		if (begin == null || end == null) {
			throw new IllegalArgumentException("begin and end are required");
		}
		if (!begin.isBefore(end)) {
			throw new IllegalArgumentException("begin must be before end");
		}
	}

	public boolean contains(long timestampMillis) {
		return timestampMillis >= begin.toEpochMilli() && timestampMillis < end.toEpochMilli();
	}

	public Duration duration() {
		return Duration.between(begin, end);
	}

}
