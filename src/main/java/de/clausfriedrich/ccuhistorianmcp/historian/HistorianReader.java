package de.clausfriedrich.ccuhistorianmcp.historian;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Read access to the CCU-Historian, as needed by the MCP tools. Implemented by
 * {@link HistorianClient}; tests use an in-memory implementation.
 * <p>
 * All methods throw {@link HistorianException} if the Historian cannot be
 * reached or reports an error.
 */
public interface HistorianReader {

	/** All data points (Historian method {@code getDataPoint}). */
	List<DataPoint> getAllDataPoints();

	/**
	 * Latest archived value per data point (Historian method {@code getValue}).
	 * Data points without any value are missing in the result.
	 */
	Map<Long, Sample> getLatestValues(Collection<Long> ids);

	/**
	 * Raw values with {@code begin <= timestamp < end}, sorted by time, without
	 * interpolation (Historian method {@code getTimeSeriesRaw}).
	 */
	List<Sample> getRawSamples(long id, Instant begin, Instant end);

	/**
	 * Value that is valid at {@code at}: the last value at or before that time,
	 * with {@code at} as timestamp (Historian method {@code getTimeSeries}, which
	 * holds the previous value for discrete data points). Only meaningful for
	 * numeric data points with {@code continuous=false}; empty if there is no
	 * earlier value.
	 */
	Optional<Sample> getHeldValueAt(long id, Instant at);

	/**
	 * Latest end of a time range that makes sense for the data point. The archive
	 * has no future values, so this is {@code now}; computed data points that can
	 * be calculated ahead (astronomy) return a later time.
	 */
	default Instant latestEnd(long id, Instant now) {
		return now;
	}

}
