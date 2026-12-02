package de.clausfriedrich.ccuhistorianmcp.historian;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;

import org.junit.jupiter.api.Test;

class HistorianConfigTest {

	@Test
	void urlMissing() {
		assertThrows(IllegalArgumentException.class, () -> HistorianConfig.fromEnvironment(Map.of()));
		assertThrows(IllegalArgumentException.class,
				() -> HistorianConfig.fromEnvironment(Map.of("HISTORIAN_URL", "  ")));
	}

	@Test
	void onlyHttpAndHttps() {
		assertThrows(IllegalArgumentException.class,
				() -> HistorianConfig.fromEnvironment(Map.of("HISTORIAN_URL", "192.168.1.10:8082")));
		assertThrows(IllegalArgumentException.class,
				() -> HistorianConfig.fromEnvironment(Map.of("HISTORIAN_URL", "ftp://historian")));
	}

	@Test
	void trailingSlashIsRemoved() {
		HistorianConfig config = HistorianConfig.fromEnvironment(Map.of("HISTORIAN_URL", "http://historian:8082/"));

		assertEquals("http://historian:8082/query/jsonrpc.gy", config.jsonRpcEndpoint().toString());
	}

	@Test
	void blankApiKeyCountsAsNotSet() {
		HistorianConfig config = HistorianConfig
			.fromEnvironment(Map.of("HISTORIAN_URL", "http://historian", "HISTORIAN_API_KEY", " "));

		assertNull(config.apiKey());
		assertEquals("http://historian/query/jsonrpc.gy", config.jsonRpcEndpoint().toString());
	}

	@Test
	void toStringHidesApiKey() {
		HistorianConfig config = HistorianConfig
			.fromEnvironment(Map.of("HISTORIAN_URL", "http://historian", "HISTORIAN_API_KEY", "secret"));

		assertFalse(config.toString().contains("secret"));
	}

}
