package de.clausfriedrich.ccuhistorianmcp.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import de.clausfriedrich.ccuhistorianmcp.CcuHistorianMcpServer;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint.Attributes;
import de.clausfriedrich.ccuhistorianmcp.historian.DataPoint.DataPointId;
import de.clausfriedrich.ccuhistorianmcp.historian.InMemoryHistorian;
import de.clausfriedrich.ccuhistorianmcp.limits.Limits;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ListToolsResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;

/**
 * Starts the real HTTP server (Jetty + SDK transport) on a free local port and
 * talks to it with the SDK's own HTTP client, as Claude Code would.
 */
class HttpTransportServerTest {

	private static final String TOKEN = "test-token-0123456789abcdef012345";

	private static final List<DataPoint> DATA = List.of(new DataPoint(12L,
			new DataPointId("HmIP-RF", "000A00000000A1:1", "ACTUAL_TEMPERATURE"), true, false, false,
			new Attributes("Temperatur Bad", "Bad", "Heizung", "°C", "FLOAT", -3276.8, 3276.7, null)));

	private static HttpTransportServer server;

	private static String baseUrl;

	private final HttpClient http = HttpClient.newHttpClient();

	@BeforeAll
	static void start() throws Exception {
		server = start(60);
		baseUrl = "http://127.0.0.1:" + server.port();
	}

	private static HttpTransportServer start(int requestsPerMinute) throws Exception {
		McpJsonMapper jsonMapper = McpJsonDefaults.getMapper();
		return HttpTransportServer.start("127.0.0.1", 0, TOKEN, requestsPerMinute, jsonMapper,
				spec -> CcuHistorianMcpServer
					.configure(spec, new InMemoryHistorian(DATA), jsonMapper, Limits.DEFAULTS)
					.build());
	}

	@AfterAll
	static void stop() throws Exception {
		server.close();
	}

	private static McpSyncClient client(String token) {
		HttpClientStreamableHttpTransport transport = HttpClientStreamableHttpTransport.builder(baseUrl)
			.endpoint(HttpTransportServer.MCP_ENDPOINT)
			.httpRequestCustomizer((builder, method, endpoint, body, context) -> builder.header("Authorization",
					"Bearer " + token))
			.build();
		return McpClient.sync(transport).requestTimeout(Duration.ofSeconds(10)).build();
	}

	@Test
	void mcpClientCanListAndCallTools() {
		try (McpSyncClient client = client(TOKEN)) {
			assertEquals("ccu-historian-mcp", client.initialize().serverInfo().name());

			ListToolsResult tools = client.listTools();
			assertEquals(List.of("search_datapoints", "list_rooms_and_functions", "get_latest_values", "get_statistics",
					"get_timeseries", "get_state_durations", "get_counter_delta", "get_datapoint_details"),
					tools.tools().stream().map(t -> t.name()).toList());
			assertTrue(tools.tools().stream().allMatch(t -> t.annotations().readOnlyHint()), "all tools read-only");
			assertTrue(tools.tools().stream().noneMatch(t -> t.annotations().destructiveHint()));

			CallToolResult result = client
				.callTool(CallToolRequest.builder().name("search_datapoints").arguments(Map.of("text", "bad")).build());
			assertFalse(Boolean.TRUE.equals(result.isError()));
			String json = ((TextContent) result.content().get(0)).text();
			assertTrue(json.contains("\"id\":12"), json);
		}
	}

	@Test
	void rejectsRequestWithoutToken() throws Exception {
		assertEquals(401, post(null, null).statusCode());
	}

	@Test
	void rejectsRequestWithWrongToken() throws Exception {
		HttpResponse<String> response = post("wrong-token", null);

		assertEquals(401, response.statusCode());
		assertTrue(response.headers().firstValue("WWW-Authenticate").orElse("").startsWith("Bearer"));
	}

	@Test
	void rejectsBrowserRequestWithOrigin() throws Exception {
		assertEquals(403, post(TOKEN, "http://evil.example").statusCode());
	}

	@Test
	void toolCallsAreLimited() {
		try (McpSyncClient client = client(TOKEN)) {
			assertTrue(client.initialize().instructions().contains("at most 366 days"));

			CallToolResult result = client.callTool(CallToolRequest.builder()
				.name("get_statistics")
				.arguments(Map.of("ids", List.of(12), "begin", "-400d"))
				.build());

			assertTrue(result.isError());
			String text = ((TextContent) result.content().get(0)).text();
			assertTrue(text.contains("at most 366 days per call"), text);
		}
	}

	@Test
	void requestsPerMinuteAreLimitedSeparatelyWithAndWithoutToken() throws Exception {
		try (HttpTransportServer limited = start(3)) {
			String url = "http://127.0.0.1:" + limited.port();
			for (int i = 0; i < 3; i++) {
				assertEquals(401, post(url, "wrong-token", null).statusCode());
			}
			assertEquals(429, post(url, "wrong-token", null).statusCode());

			for (int i = 0; i < 3; i++) {
				assertEquals(200, post(url, TOKEN, null).statusCode(), "not affected by the wrong tokens");
			}
			HttpResponse<String> refused = post(url, TOKEN, null);
			assertEquals(429, refused.statusCode());
			long retryAfter = Long.parseLong(refused.headers().firstValue("Retry-After").orElseThrow());
			assertTrue(retryAfter > 0 && retryAfter <= 60, "Retry-After: " + retryAfter);

			assertEquals(200, http
				.send(HttpRequest.newBuilder(URI.create(url + HttpTransportServer.HEALTH_ENDPOINT)).build(),
						HttpResponse.BodyHandlers.ofString())
				.statusCode());
		}
	}

	@Test
	void healthNeedsNoToken() throws Exception {
		HttpResponse<String> response = http.send(
				HttpRequest.newBuilder(URI.create(baseUrl + HttpTransportServer.HEALTH_ENDPOINT)).GET().build(),
				HttpResponse.BodyHandlers.ofString());

		assertEquals(200, response.statusCode());
		assertEquals("ok", response.body());
	}

	@Test
	void containerHealthCheckSeesRunningServer() {
		assertTrue(HealthCheck.check(Map.of("MCP_TRANSPORT", "http", "MCP_AUTH_TOKEN", TOKEN, "MCP_BIND_ADDRESS",
				"127.0.0.1", "MCP_PORT", String.valueOf(server.port()))));
	}

	@Test
	void containerHealthCheckFailsWithoutServer() throws Exception {
		int freePort;
		try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
			freePort = socket.getLocalPort();
		}
		assertFalse(HealthCheck.check(Map.of("MCP_TRANSPORT", "http", "MCP_AUTH_TOKEN", TOKEN, "MCP_BIND_ADDRESS",
				"127.0.0.1", "MCP_PORT", String.valueOf(freePort))));
	}

	/** Raw MCP "initialize" request, optionally with token and Origin header. */
	private HttpResponse<String> post(String token, String origin) throws Exception {
		return post(baseUrl, token, origin);
	}

	private HttpResponse<String> post(String url, String token, String origin) throws Exception {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url + HttpTransportServer.MCP_ENDPOINT))
			.header("Content-Type", "application/json")
			.header("Accept", "application/json, text/event-stream")
			.POST(HttpRequest.BodyPublishers.ofString("""
					{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25",\
					"capabilities":{},"clientInfo":{"name":"test","version":"1"}}}"""));
		if (token != null) {
			request.header("Authorization", "Bearer " + token);
		}
		if (origin != null) {
			request.header("Origin", origin);
		}
		return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
	}

}
