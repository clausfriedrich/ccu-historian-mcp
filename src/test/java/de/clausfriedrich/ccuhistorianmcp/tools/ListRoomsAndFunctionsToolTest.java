package de.clausfriedrich.ccuhistorianmcp.tools;

import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.request;
import static de.clausfriedrich.ccuhistorianmcp.tools.TestData.text;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

class ListRoomsAndFunctionsToolTest {

	@Test
	void countsCommaSeparatedNamesSeparately() {
		String json = text(new ListRoomsAndFunctionsTool(TestData.historian(), TestData.MAPPER)
			.call(request(ListRoomsAndFunctionsTool.NAME, Map.of())));

		assertTrue(json.contains("\"totalDataPoints\":5"), json);
		assertTrue(json.contains(
				"\"rooms\":[{\"name\":\"Bad\",\"dataPoints\":1},{\"name\":\"Büro\",\"dataPoints\":1},{\"name\":\"Keller\",\"dataPoints\":2}]"),
				json);
		assertTrue(json.contains("\"dataPointsWithoutRoom\":2"), json);
		assertTrue(json.contains("{\"name\":\"Klima\",\"dataPoints\":1}"), json);
		assertTrue(json.contains("{\"name\":\"Umwelt\",\"dataPoints\":1}"), json);
		assertTrue(json.contains("\"dataPointsWithoutFunction\":3"), json);
	}

}
