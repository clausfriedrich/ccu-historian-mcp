package de.clausfriedrich.ccuhistorianmcp.historian;

import java.time.Instant;

/**
 * One archived value of a data point.
 *
 * @param timestamp milliseconds since 1970-01-01 UTC
 * @param value     {@link Double} for numeric data points (BOOL as 0.0/1.0), {@link String} for
 *                  text data points, possibly {@code null}
 * @param state     status bits of the Historian: bits 0-1 quality (0 bad, 1 questionable,
 *                  2 not supported, which is normal for CCU values, 3 good), 4 = preprocessed,
 *                  8 = first value of the data point after the Historian was started
 */
public record Sample(long timestamp, Object value, int state) {

	public Instant time() {
		return Instant.ofEpochMilli(timestamp);
	}

	/** Value as number, or {@code null} if it is not numeric. */
	public Double number() {
		return value instanceof Number n ? n.doubleValue() : null;
	}

}
