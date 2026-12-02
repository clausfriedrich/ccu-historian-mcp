package de.clausfriedrich.ccuhistorianmcp.historian;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Read-only access to the JSON-RPC interface of the CCU-Historian
 * ({@code <HISTORIAN_URL>/query/jsonrpc.gy}).
 * <p>
 * Request (HTTP POST, {@code Content-Type: application/json}):
 * <pre>{"id":1,"method":"getDataPoint","params":[]}</pre>
 * Response according to the Historian documentation: {@code {"id":..,"result":..}} or
 * {@code {"id":..,"error":{"code":..,"message":..}}}.
 * <p>
 * Deliberately read-only. {@code setValue} and {@code executeScript} are not
 * offered here: this server never switches anything.
 */
public class HistorianClient {

	private static final Logger log = LoggerFactory.getLogger(HistorianClient.class);

	/** How many characters of an unexpected response are included in error messages. */
	private static final int MAX_BODY_IN_ERROR = 300;

	private final HistorianConfig config;

	private final URI endpoint;

	private final HttpClient http;

	private final JsonMapper json;

	private final AtomicLong nextId = new AtomicLong(1);

	public HistorianClient(HistorianConfig config) {
		this.config = config;
		this.endpoint = config.jsonRpcEndpoint();
		this.http = HttpClient.newBuilder().connectTimeout(config.timeout()).build();
		// Ignore unknown fields: the Historian returns more than we map.
		this.json = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
	}

	/**
	 * All data points: {@code getDataPoint} with {@code "params":[]}.
	 * Verified with version 4.1.2: if {@code params} is omitted entirely, the
	 * Historian responds with {@code -32600 Request object invalid}.
	 */
	public List<DataPoint> getAllDataPoints() {
		JsonNode result = call("getDataPoint", List.of());
		try {
			return json.convertValue(result, new TypeReference<List<DataPoint>>() {
			});
		}
		catch (JacksonException | IllegalArgumentException e) {
			throw new HistorianException("The Historian's data point list has an unexpected format: "
					+ e.getMessage(), e);
		}
	}

	/**
	 * Performs a JSON-RPC call and returns the content of {@code result}.
	 *
	 * @throws HistorianException on connection, HTTP or Historian errors
	 */
	JsonNode call(String method, List<?> params) {
		long id = nextId.getAndIncrement();
		Map<String, Object> request = new LinkedHashMap<>();
		request.put("id", id);
		request.put("method", method);
		request.put("params", params);
		String requestBody = json.writeValueAsString(request);

		HttpRequest httpRequest = HttpRequest.newBuilder(endpoint)
			.timeout(config.timeout())
			.header("Content-Type", "application/json")
			.header("Accept", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
			.build();

		log.debug("Historian call {} (id {})", method, id);
		HttpResponse<String> response;
		try {
			response = http.send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		}
		catch (IOException e) {
			// Name the base URL, never the endpoint with the key
			throw new HistorianException("The Historian at " + config.baseUrl() + " is not reachable: "
					+ e.getClass().getSimpleName() + (e.getMessage() == null ? "" : " (" + e.getMessage() + ")"), e);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new HistorianException("The request to the Historian was interrupted.", e);
		}

		String body = response.body();
		int status = response.statusCode();
		if (status >= 300 && status < 400) {
			// Deliberately no automatic redirect: depending on the status, a POST would turn into a GET.
			// Typical case: a reverse proxy redirects http:// to https://.
			String target = response.headers().firstValue("Location").map(HistorianClient::withoutQuery).orElse("?");
			throw new HistorianException("The Historian redirects (HTTP " + status + ") to " + target + ". Please set "
					+ HistorianConfig.ENV_URL + " to that address, e.g. https:// instead of http://.");
		}
		if (status != 200) {
			String hint = (status == 401 || status == 403) ? " Is an API key required (HISTORIAN_API_KEY)?" : "";
			throw new HistorianException(
					"The Historian responded with HTTP status " + status + "." + hint + " Response: " + abbreviate(body));
		}

		RpcResponse rpc;
		try {
			rpc = json.readValue(body, RpcResponse.class);
		}
		catch (JacksonException e) {
			throw new HistorianException("The Historian's response is not valid JSON-RPC: " + abbreviate(body), e);
		}
		if (rpc.error() != null) {
			throw new HistorianException("The Historian reported an error for " + method + ": "
					+ rpc.error().message() + " (code " + rpc.error().code() + ")");
		}
		if (rpc.result() == null || rpc.result().isNull()) {
			throw new HistorianException("The Historian's response contains neither 'result' nor 'error'.");
		}
		return rpc.result();
	}

	/** Redirect target without query, so that an API key it may contain does not show up in the message. */
	private static String withoutQuery(String location) {
		int query = location.indexOf('?');
		return query < 0 ? location : location.substring(0, query);
	}

	private static String abbreviate(String text) {
		if (text == null || text.isEmpty()) {
			return "(empty)";
		}
		String oneLine = text.replaceAll("\\s+", " ").strip();
		return oneLine.length() <= MAX_BODY_IN_ERROR ? oneLine : oneLine.substring(0, MAX_BODY_IN_ERROR) + " …";
	}

	/** Envelope of a JSON-RPC response. {@code result} stays a raw JSON tree because its content differs per method. */
	record RpcResponse(Object id, JsonNode result, RpcError error) {
	}

	record RpcError(Integer code, String message) {
	}

}
