package de.clausfriedrich.ccuhistorianmcp.virtual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import de.clausfriedrich.ccuhistorianmcp.analysis.TimeSpec;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint.Attributes;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint.DataPointId;
import de.clausfriedrich.ccuhistorianmcp.historian.HistorianException;
import de.clausfriedrich.ccuhistorianmcp.historian.InMemoryHistorian;
import de.clausfriedrich.ccuhistorianmcp.historian.Sample;

class VirtualHistorianTest {

	/** Berlin, so that the reference values of {@link AstronomyTest} apply. */
	static final String CONFIG = """
			{
			  "location": { "latitude": 52.52, "longitude": 13.40 },
			  "virtualDataPoints": [
			    { "id": -1, "name": "Sonne über Horizont", "category": "Astronomie", "calculation": "sunAbove", "angle": "visual" },
			    { "id": -2, "name": "Sonnenhöhe", "category": "Astronomie", "calculation": "sunAltitude" },
			    { "id": -3, "name": "Astronomische Dämmerung", "category": "Astronomie", "calculation": "sunAbove", "angle": "astronomical" }
			  ]
			}""";

	static final Instant NOW = OffsetDateTime.parse("2026-12-21T12:00:00+01:00").toInstant();

	private static final DataPoint REAL = new DataPoint(30L, new DataPointId("BidCos-RF", "AEQ0000030:1", "TEMPERATURE"),
			true, false, false, new Attributes("Aussen", null, "Umwelt", "°C", "FLOAT", -40.0, 80.0, null));

	private static VirtualHistorian historian(InMemoryHistorian archive) {
		return new VirtualHistorian(archive, VirtualConfig.parse(CONFIG, "test.json"), Clock.fixed(NOW, TimeSpec.ZONE));
	}

	private static Instant at(String iso) {
		return OffsetDateTime.parse(iso).toInstant();
	}

	@Test
	void virtualDataPointsAreAddedToTheArchive() {
		List<DataPoint> all = historian(new InMemoryHistorian(List.of(REAL))).getAllDataPoints();

		assertEquals(4, all.size());
		assertEquals(REAL, all.get(0));
		DataPoint sun = all.get(1);
		assertEquals(-1L, sun.idx());
		assertTrue(sun.isComputed());
		assertFalse(REAL.isComputed());
		assertEquals("Computed.Astronomy.SUN_ABOVE_VISUAL", sun.iseName());
		assertEquals("Sonne über Horizont", sun.displayName());
		assertEquals("Astronomie", sun.function());
		assertEquals("BOOL", sun.type());
		assertFalse(sun.continuous());
		assertTrue(sun.attributes().comment().contains("sunrise (to 1) and sunset (to 0)"));
		DataPoint altitude = all.get(2);
		assertEquals("FLOAT", altitude.type());
		assertEquals("°", altitude.unit());
		assertTrue(altitude.continuous());
	}

	@Test
	void sameIdInTheArchiveIsAnError() {
		DataPoint clash = new DataPoint(-2L, new DataPointId("BidCos-RF", "X", "Y"), true, false, false, null);

		HistorianException e = assertThrows(HistorianException.class,
				() -> historian(new InMemoryHistorian(List.of(clash))).getAllDataPoints());
		assertTrue(e.getMessage().contains("ID -2"), e.getMessage());
	}

	@Test
	void archivedRequestsArePassedOn() {
		InMemoryHistorian archive = new InMemoryHistorian(List.of(REAL)).add(30, at("2026-12-21T10:00:00+01:00"), 3.5);
		VirtualHistorian historian = historian(archive);

		assertEquals(1, historian.getRawSamples(30, at("2026-12-21T00:00:00+01:00"), NOW).size());
		Map<Long, Sample> latest = historian.getLatestValues(List.of(30L, -1L));
		assertEquals(3.5, latest.get(30L).value());
		assertEquals(NOW, historian.latestEnd(30, NOW));
		assertTrue(historian.latestEnd(-1, NOW).isAfter(NOW.plusSeconds(365L * 24 * 3600)));
	}

	@Test
	void stateValuesAreTheChanges() {
		VirtualHistorian historian = historian(new InMemoryHistorian(List.of()));

		List<Sample> samples = historian.getRawSamples(-1, at("2026-12-21T00:00:00+01:00"),
				at("2026-12-22T00:00:00+01:00"));

		assertEquals(2, samples.size());
		assertEquals(1.0, samples.get(0).value());
		assertEquals(0.0, samples.get(1).value());
		assertEquals(VirtualDataPoint.STATE_GOOD, samples.get(0).state());
	}

	@Test
	void latestStateIsTheLastChange() {
		VirtualHistorian historian = historian(new InMemoryHistorian(List.of()));

		// at noon the sun is up since sunrise at about 08:14
		Sample latest = historian.getLatestValues(List.of(-1L)).get(-1L);
		assertEquals(1.0, latest.value());
		assertTrue(Math.abs(latest.timestamp() - at("2026-12-21T08:14:00+01:00").toEpochMilli()) < 120_000,
				TimeSpec.format(latest.timestamp()));
		assertEquals(1.0, historian.getHeldValueAt(-1, NOW).orElseThrow().value());
		assertEquals(0.0, historian.getHeldValueAt(-1, at("2026-12-21T20:00:00+01:00")).orElseThrow().value());
	}

	@Test
	void measuredValuesOnTheGrid() {
		VirtualHistorian historian = historian(new InMemoryHistorian(List.of()));

		List<Sample> samples = historian.getRawSamples(-2, at("2026-12-21T12:00:00+01:00"),
				at("2026-12-21T13:00:00+01:00"));

		assertEquals(12, samples.size());
		assertEquals(at("2026-12-21T12:05:00+01:00").toEpochMilli(), samples.get(1).timestamp());
		assertEquals(14.1, (Double) samples.get(1).value(), 0.3);
		Sample now = historian.getLatestValues(List.of(-2L)).get(-2L);
		assertEquals(NOW.toEpochMilli(), now.timestamp());
	}

}
