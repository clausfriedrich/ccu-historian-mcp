package de.clausfriedrich.ccuhistorianmcp.historian;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import de.clausfriedrich.ccuhistorianmcp.limits.CallLimiter;
import de.clausfriedrich.ccuhistorianmcp.limits.CallTimeoutException;
import de.clausfriedrich.ccuhistorianmcp.limits.Limits;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;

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
	void readsLatestValuesForSeveralIds() {
		// format of getValue with a list, as returned by version 4.1.2
		fake.respond(200, """
				{"id":1,"result":[{"timestamp":1796441621812,"value":21.5,"state":2},
				{"timestamp":1796441000000,"value":0.0,"state":10}]}""");

		Map<Long, Sample> values = client(null).getLatestValues(List.of(30L, 31L));

		assertTrue(fake.lastBody.contains("\"method\":\"getValue\""), fake.lastBody);
		assertTrue(fake.lastBody.contains("\"params\":[[\"30\",\"31\"]]"), fake.lastBody);
		assertEquals(new Sample(1796441621812L, 21.5, 2), values.get(30L));
		assertEquals(10, values.get(31L).state());
	}

	@Test
	void readsRawTimeSeries() {
		// compact time series as returned by getTimeSeriesRaw; the "dataPoint" field is ignored
		fake.respond(200, """
				{"id":1,"result":{"timestamps":[1000,2000,3000],"values":[1.5,"text",null],"states":[2,2,0],
				"dataPoint":{"idx":30}}}""");

		List<Sample> samples = client(null).getRawSamples(30, Instant.ofEpochMilli(500), Instant.ofEpochMilli(4000));

		assertTrue(fake.lastBody.contains("\"method\":\"getTimeSeriesRaw\""), fake.lastBody);
		assertTrue(fake.lastBody.contains("\"params\":[\"30\",500,4000]"), fake.lastBody);
		assertEquals(List.of(new Sample(1000, 1.5, 2), new Sample(2000, "text", 2), new Sample(3000, null, 0)),
				samples);
	}

	@Test
	void heldValueComesFromGetTimeSeries() {
		// getTimeSeries moves the last earlier value to the begin and adds a hold entry at the end
		fake.respond(200, """
				{"id":1,"result":{"timestamps":[5000,5001],"values":[1.0,1.0],"states":[2,2]}}""");

		Optional<Sample> held = client(null).getHeldValueAt(31, Instant.ofEpochMilli(5000));

		assertTrue(fake.lastBody.contains("\"method\":\"getTimeSeries\""), fake.lastBody);
		assertTrue(fake.lastBody.contains("\"params\":[\"31\",5000,5001]"), fake.lastBody);
		assertEquals(1.0, held.orElseThrow().number());

		fake.respond(200, "{\"id\":1,\"result\":{\"timestamps\":[],\"values\":[],\"states\":[]}}");
		assertTrue(client(null).getHeldValueAt(31, Instant.ofEpochMilli(5000)).isEmpty());
	}

	@Test
	void readsAdditionalDataPointFields() {
		fake.respond(200, FakeHistorian.resource("getDataPoint-all.json"));

		DataPoint shutter = client(null).getAllDataPoints().get(0);

		assertNull(shutter.historyString()); // not in the test file
		assertEquals(0, shutter.managementFlags());
		assertEquals("VALUES", shutter.attributes().paramSet());
		assertEquals(1, shutter.attributes().tabOrder());
		assertEquals("FLOAT", shutter.type());
		assertTrue(shutter.isNumeric());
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

	@Test
	void timeoutAlsoCoversTheResponseBody() {
		fake.respond(200, "{\"id\":1,\"result\":[]}").delayBody(3000);
		HistorianClient client = new HistorianClient(
				new HistorianConfig(fake.baseUrl(), null, Duration.ofMillis(300)));

		HistorianException e = assertThrows(HistorianException.class, client::getAllDataPoints);

		assertTrue(e.getMessage().contains("not reachable"), e.getMessage());
	}

	@Test
	void endOfTheToolCallIsNotMistakenForMissingValues() {
		fake.respond(200, "{\"id\":1,\"result\":[]}").delayBody(3000);
		SyncToolSpecification tool = SyncToolSpecification.builder()
			.tool(Tool.builder("test", McpJsonDefaults.getMapper(), "{\"type\":\"object\"}").build())
			.callHandler((exchange, request) -> {
				assertThrows(CallTimeoutException.class, () -> client(null).getLatestValues(List.of(30L, 31L)));
				return CallToolResult.builder().addTextContent("ok").build();
			})
			.build();
		Limits limits = new Limits(366, 1, Duration.ofMillis(300), 60);

		new CallLimiter(limits).limit(tool).callHandler().apply(null, null);
	}

}
