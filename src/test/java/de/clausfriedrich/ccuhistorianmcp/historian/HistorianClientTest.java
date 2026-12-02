package de.clausfriedrich.ccuhistorianmcp.historian;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The test data in {@code getDataPoint-all.json} is made up (no real
 * addresses): same structure as the response of version 4.1.2, including
 * extra fields that must be ignored. Comma-separated functions occur there;
 * several rooms in one text are assumed.
 */
class HistorianClientTest {

	private FakeHistorian fake;

	@BeforeEach
	void start() {
		fake = new FakeHistorian();
	}

	@AfterEach
	void stop() {
		fake.close();
	}

	private HistorianClient client(String apiKey) {
		return new HistorianClient(new HistorianConfig(fake.baseUrl(), apiKey, Duration.ofSeconds(5)));
	}

	@Test
	void readsAllDataPoints() {
		fake.respond(200, FakeHistorian.resource("getDataPoint-all.json"));

		List<DataPoint> dps = client(null).getAllDataPoints();

		assertEquals(4, dps.size());
		DataPoint shutter = dps.get(0);
		assertEquals(39L, shutter.idx());
		assertEquals("BidCos-RF.HEQ0000001:1.LEVEL", shutter.iseName());
		assertEquals("Rollladen Terrasse", shutter.displayName());
		assertEquals("Wohnzimmer", shutter.room());
		assertEquals("Verschluss", shutter.function());
		assertEquals("100%", shutter.attributes().unit());
		assertTrue(shutter.continuous());

		DataPoint window = dps.get(2);
		assertNull(window.room());
		assertEquals(0.0, window.attributes().minimum());

		DataPoint weather = dps.get(3);
		assertEquals("Küche, Garten", weather.room());
		assertEquals("Batterie betrieben, Umwelt", weather.function());
		assertNull(weather.attributes().minimum());
	}

	@Test
	void redirectLeadsToClearHint() {
		fake.redirect(301, "https://historian.example/query/jsonrpc.gy?k=secret");

		HistorianException e = assertThrows(HistorianException.class, () -> client("secret").getAllDataPoints());

		assertTrue(e.getMessage().contains("https://historian.example/query/jsonrpc.gy"), e.getMessage());
		assertTrue(e.getMessage().contains("HISTORIAN_URL"), e.getMessage());
		assertFalse(e.getMessage().contains("secret"), "key must not appear in the message");
	}

	@Test
	void sendsJsonRpcViaPost() {
		fake.respond(200, "{\"id\":1,\"result\":[]}");

		client(null).getAllDataPoints();

		assertEquals("POST", fake.lastMethod);
		assertEquals("application/json", fake.lastContentType);
		assertTrue(fake.lastBody.contains("\"method\":\"getDataPoint\""), fake.lastBody);
		assertTrue(fake.lastBody.contains("\"params\":[]"), fake.lastBody);
		assertNull(fake.lastQuery, "no parameter k without API key");
	}

	@Test
	void sendsApiKeyAsParameterK() {
		fake.respond(200, "{\"id\":1,\"result\":[]}");

		client("secret&1").getAllDataPoints();

		assertEquals("k=secret%261", fake.lastQuery);
	}

	@Test
	void passesOnHistorianError() {
		fake.respond(200, "{\"id\":1,\"error\":{\"code\":-32601,\"message\":\"Method not found\"}}");

		HistorianException e = assertThrows(HistorianException.class, () -> client(null).getAllDataPoints());

		assertTrue(e.getMessage().contains("Method not found"), e.getMessage());
		assertTrue(e.getMessage().contains("-32601"), e.getMessage());
	}

	@Test
	void httpErrorHintsAtApiKey() {
		fake.respond(403, "Forbidden");

		HistorianException e = assertThrows(HistorianException.class, () -> client("wrong").getAllDataPoints());

		assertTrue(e.getMessage().contains("403"), e.getMessage());
		assertTrue(e.getMessage().contains("HISTORIAN_API_KEY"), e.getMessage());
		assertFalse(e.getMessage().contains("wrong"), "key must not appear in the message");
	}

	@Test
	void rejectsNonJsonResponse() {
		fake.respond(200, "<html>Start page</html>");

		HistorianException e = assertThrows(HistorianException.class, () -> client(null).getAllDataPoints());

		assertTrue(e.getMessage().contains("not valid JSON-RPC"), e.getMessage());
	}

	@Test
	void historianNotReachable() {
		URI baseUrl = fake.baseUrl();
		fake.close(); // the port is free afterwards, nobody answers
		HistorianClient client = new HistorianClient(new HistorianConfig(baseUrl, "secret", Duration.ofSeconds(2)));

		HistorianException e = assertThrows(HistorianException.class, client::getAllDataPoints);

		assertTrue(e.getMessage().contains("not reachable"), e.getMessage());
		assertFalse(e.getMessage().contains("secret"), "key must not appear in the message");
	}

}
