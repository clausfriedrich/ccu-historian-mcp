package de.clausfriedrich.ccuhistorianmcp.historian;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint.Attributes;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint.DataPointId;

class DataPointSearchTest {

	private static final List<DataPoint> ALL = List.of( //
			dp(39, "BidCos-RF", "HEQ0000001:1", "LEVEL", "Rollladen Terrasse", "Wohnzimmer", "Verschluss"),
			dp(12, "HmIP-RF", "000A00000000A1:1", "ACTUAL_TEMPERATURE", "Temperatur Bad", "Bad", "Heizung"),
			dp(14, "HmIP-RF", "000A00000000B1:1", "ACTUAL_TEMPERATURE", "Temperatur Wohnzimmer", "Wohnzimmer",
					"Heizung"),
			dp(13, "HmIP-RF", "000A00000000A2:1", "STATE", "Fenster Bad", null, null));

	private static DataPoint dp(long idx, String iface, String address, String identifier, String name, String room,
			String function) {
		return new DataPoint(idx, new DataPointId(iface, address, identifier), true, false, false,
				new Attributes(name, room, function, null, null, null, null, null));
	}

	private static List<Long> ids(DataPointSearch.Result result) {
		return result.dataPoints().stream().map(DataPoint::idx).toList();
	}

	@Test
	void withoutCriteriaReturnsAllSortedById() {
		DataPointSearch.Result result = DataPointSearch.search(ALL, new DataPointSearch.Criteria(null, null, null, null, 0));

		assertEquals(List.of(12L, 13L, 14L, 39L), ids(result));
		assertEquals(4, result.totalMatches());
		assertFalse(result.truncated());
	}

	@Test
	void freeTextRequiresAllWords() {
		DataPointSearch.Result result = DataPointSearch.search(ALL,
				new DataPointSearch.Criteria("temperatur WOHNZIMMER", null, null, null, 0));

		assertEquals(List.of(14L), ids(result));
	}

	@Test
	void freeTextAlsoMatchesIseName() {
		DataPointSearch.Result result = DataPointSearch.search(ALL,
				new DataPointSearch.Criteria("actual_temperature", null, null, null, 0));

		assertEquals(List.of(12L, 14L), ids(result));
	}

	@Test
	void roomAndFunction() {
		DataPointSearch.Result result = DataPointSearch.search(ALL,
				new DataPointSearch.Criteria(null, "wohn", "heiz", null, 0));

		assertEquals(List.of(14L), ids(result));
	}

	@Test
	void roomFilterSkipsDataPointsWithoutRoom() {
		DataPointSearch.Result result = DataPointSearch.search(ALL, new DataPointSearch.Criteria(null, "Bad", null, null, 0));

		assertEquals(List.of(12L), ids(result));
	}

	@Test
	void deviceAddressAndInterface() {
		assertEquals(List.of(12L, 13L), ids(DataPointSearch.search(ALL,
				new DataPointSearch.Criteria(null, null, null, "000a00000000a", 0))));
		assertEquals(List.of(39L),
				ids(DataPointSearch.search(ALL, new DataPointSearch.Criteria(null, null, null, "bidcos", 0))));
	}

	@Test
	void limitTruncatesAndReportsTotal() {
		DataPointSearch.Result result = DataPointSearch.search(ALL, new DataPointSearch.Criteria(null, null, null, null, 2));

		assertEquals(List.of(12L, 13L), ids(result));
		assertEquals(4, result.totalMatches());
		assertTrue(result.truncated());
	}

	@Test
	void limitHasUpperBound() {
		assertEquals(DataPointSearch.MAX_LIMIT, new DataPointSearch.Criteria(null, null, null, null, 100_000).limit());
		assertEquals(DataPointSearch.DEFAULT_LIMIT, new DataPointSearch.Criteria(null, null, null, null, -1).limit());
	}

}
