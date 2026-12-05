package de.clausfriedrich.ccuhistorianmcp.historian;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Historian stand-in for tool tests: data points and values in memory, with
 * the same range semantics as the real Historian ({@code begin <= t < end}).
 */
public final class InMemoryHistorian implements HistorianReader {

	private final List<DataPoint> dataPoints;

	private final Map<Long, List<Sample>> samples = new HashMap<>();

	private RuntimeException failure;

	/** Number of {@link #getRawSamples} calls, to check chunked reading. */
	public int rawCalls;

	public InMemoryHistorian(List<DataPoint> dataPoints) {
		this.dataPoints = List.copyOf(dataPoints);
	}

	/** Adds a value with state 2 (normal for CCU values). */
	public InMemoryHistorian add(long id, Instant time, Object value) {
		Object stored = value instanceof Number n ? (Object) n.doubleValue() : value;
		List<Sample> list = samples.computeIfAbsent(id, k -> new ArrayList<>());
		list.add(new Sample(time.toEpochMilli(), stored, 2));
		list.sort(Comparator.comparingLong(Sample::timestamp));
		return this;
	}

	/** Every call fails with this exception. */
	public InMemoryHistorian failWith(RuntimeException failure) {
		this.failure = failure;
		return this;
	}

	private void check() {
		if (failure != null) {
			throw failure;
		}
	}

	@Override
	public List<DataPoint> getAllDataPoints() {
		check();
		return dataPoints;
	}

	@Override
	public Map<Long, Sample> getLatestValues(Collection<Long> ids) {
		check();
		Map<Long, Sample> result = new LinkedHashMap<>();
		for (Long id : ids) {
			List<Sample> list = samples.get(id);
			if (list != null && !list.isEmpty()) {
				result.put(id, list.get(list.size() - 1));
			}
		}
		return result;
	}

	@Override
	public List<Sample> getRawSamples(long id, Instant begin, Instant end) {
		check();
		rawCalls++;
		return samples.getOrDefault(id, List.of())
			.stream()
			.filter(s -> s.timestamp() >= begin.toEpochMilli() && s.timestamp() < end.toEpochMilli())
			.toList();
	}

	@Override
	public Optional<Sample> getHeldValueAt(long id, Instant at) {
		check();
		Sample held = null;
		for (Sample s : samples.getOrDefault(id, List.of())) {
			if (s.timestamp() <= at.toEpochMilli()) {
				held = s;
			}
		}
		return held == null ? Optional.empty()
				: Optional.of(new Sample(at.toEpochMilli(), held.value(), held.state()));
	}

}
