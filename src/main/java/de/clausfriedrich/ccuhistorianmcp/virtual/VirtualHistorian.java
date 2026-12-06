package de.clausfriedrich.ccuhistorianmcp.virtual;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint;
import de.clausfriedrich.ccuhistorianmcp.historian.HistorianException;
import de.clausfriedrich.ccuhistorianmcp.historian.HistorianReader;
import de.clausfriedrich.ccuhistorianmcp.historian.Sample;
import de.clausfriedrich.ccuhistorianmcp.virtual.VirtualConfig.Definition;

/**
 * Adds the virtual data points to the archive's data points. Requests for a virtual ID are
 * computed here; all others are passed on to the Historian unchanged. The tools therefore
 * treat virtual data points like any other.
 */
public final class VirtualHistorian implements HistorianReader {

	/** How far ahead astronomy data points may be computed. */
	static final Duration MAX_AHEAD = Duration.ofDays(3653);

	private final HistorianReader archive;

	private final Map<Long, VirtualDataPoint> virtual = new LinkedHashMap<>();

	private final Clock clock;

	public VirtualHistorian(HistorianReader archive, VirtualConfig config, Clock clock) {
		this.archive = archive;
		this.clock = clock;
		Astronomy astronomy = new Astronomy(config.location());
		for (Definition definition : config.dataPoints()) {
			virtual.put(definition.id(), new VirtualDataPoint(definition, astronomy));
		}
	}

	/** Number of virtual data points. */
	public int size() {
		return virtual.size();
	}

	@Override
	public List<DataPoint> getAllDataPoints() {
		List<DataPoint> archived = archive.getAllDataPoints();
		List<DataPoint> all = new ArrayList<>(archived.size() + virtual.size());
		for (DataPoint dp : archived) {
			if (dp.idx() != null && virtual.containsKey(dp.idx())) {
				throw new HistorianException("The Historian has a data point with ID " + dp.idx()
						+ ", which is also the ID of a virtual data point. Please choose another ID in "
						+ VirtualConfig.ENV_FILE + ".");
			}
			all.add(dp);
		}
		for (VirtualDataPoint v : virtual.values()) {
			all.add(v.dataPoint());
		}
		return all;
	}

	@Override
	public Map<Long, Sample> getLatestValues(Collection<Long> ids) {
		List<Long> archived = ids.stream().filter(id -> !virtual.containsKey(id)).toList();
		Map<Long, Sample> archivedValues = archived.isEmpty() ? Map.of() : archive.getLatestValues(archived);
		Instant now = clock.instant();
		Map<Long, Sample> result = new LinkedHashMap<>();
		for (Long id : ids) {
			VirtualDataPoint v = virtual.get(id);
			Sample sample = v != null ? v.latest(now) : archivedValues.get(id);
			if (sample != null) {
				result.put(id, sample);
			}
		}
		return result;
	}

	@Override
	public List<Sample> getRawSamples(long id, Instant begin, Instant end) {
		VirtualDataPoint v = virtual.get(id);
		return v != null ? v.samples(begin, end) : archive.getRawSamples(id, begin, end);
	}

	@Override
	public Optional<Sample> getHeldValueAt(long id, Instant at) {
		VirtualDataPoint v = virtual.get(id);
		return v != null ? Optional.of(v.valueAt(at)) : archive.getHeldValueAt(id, at);
	}

	@Override
	public Instant latestEnd(long id, Instant now) {
		return virtual.containsKey(id) ? now.plus(MAX_AHEAD) : archive.latestEnd(id, now);
	}

}
