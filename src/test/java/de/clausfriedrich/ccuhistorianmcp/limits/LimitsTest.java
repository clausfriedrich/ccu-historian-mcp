package de.clausfriedrich.ccuhistorianmcp.limits;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;

class LimitsTest {

	@Test
	void defaults() {
		assertEquals(new Limits(366, 2, Duration.ofSeconds(60), 60), Limits.fromEnvironment(Map.of()));
	}

	@Test
	void allLimitsCanBeSet() {
		Limits limits = Limits.fromEnvironment(Map.of("MCP_MAX_RANGE_DAYS", "800", "MCP_MAX_CONCURRENT_CALLS", "4",
				"MCP_MAX_CALL_SECONDS", " 120 ", "MCP_MAX_REQUESTS_PER_MINUTE", "300"));

		assertEquals(new Limits(800, 4, Duration.ofSeconds(120), 300), limits);
	}

	@Test
	void invalidValuesNameTheVariable() {
		for (String value : new String[] { "0", "-1", "abc", "99999999" }) {
			IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
					() -> Limits.fromEnvironment(Map.of("MCP_MAX_CALL_SECONDS", value)));
			assertTrue(e.getMessage().contains("MCP_MAX_CALL_SECONDS"), e.getMessage());
		}
	}

}
