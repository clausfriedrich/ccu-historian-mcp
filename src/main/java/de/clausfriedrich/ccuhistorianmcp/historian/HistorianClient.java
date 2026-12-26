package de.clausfriedrich.ccuhistorianmcp.historian;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import de.clausfriedrich.ccuhistorianmcp.limits.CallLimits;
import de.clausfriedrich.ccuhistorianmcp.limits.CallTimeoutException;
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
 * Deliberately read-only: only {@code getDataPoint}, {@code getValue},
 * {@code getTimeSeriesRaw} and {@code getTimeSeries} are used. Writing methods
 * and {@code executeScript}/{@code calculateTimeSeries} (code executed on the
 * Historian) are not offered here: this server never switches or writes anything.
 */
public class HistorianClient implements HistorianReader {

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
	@Override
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
	 * {@code getValue} with a list of IDs returns one entry per ID in the same order.
	 * For a data point without any value the Historian fails the whole call; then
	 * each ID is asked for on its own and IDs that fail are left out.
	 */
	@Override
	public Map<Long, Sample> getLatestValues(Collection<Long> ids) {
		List<Long> idList = List.copyOf(ids);
		Map<Long, Sample> result = new LinkedHashMap<>();
		if (idList.isEmpty()) {
			return result;
		}
		List<String> params = idList.stream().map(String::valueOf).toList();
		try {
			JsonNode values = call("getValue", List.of(params));
			for (int i = 0; i < idList.size() && i < values.size(); i++) {
				Sample sample = toSample(values.get(i));
				if (sample != null) {
					result.put(idList.get(i), sample);
				}
			}
			return result;
		}
		catch (CallTimeoutException e) {
			throw e; // otherwise missing values would look like data points without values
		}
		catch (HistorianException e) {
			if (idList.size() == 1) {
				throw e;
			}
			log.debug("getValue for {} IDs failed ({}), asking for each ID", idList.size(), e.getMessage());
		}
		for (Long id : idList) {
			try {
				Sample sample = toSample(call("getValue", List.of(String.valueOf(id))));
				if (sample != null) {
					result.put(id, sample);
				}
			}
			catch (CallTimeoutException e) {
				throw e;
			}
			catch (HistorianException e) {
				log.debug("getValue for {} failed: {}", id, e.getMessage());
			}
		}
		return result;
	}

	@Override
	public List<Sample> getRawSamples(long id, Instant begin, Instant end) {
		return toSamples(call("getTimeSeriesRaw", List.of(String.valueOf(id), begin.toEpochMilli(), end.toEpochMilli())));
	}

	/**
	 * {@code getTimeSeries} for the range [at, at + 1 ms]. For discrete data points the
	 * Historian moves the last value before {@code at} to {@code at} (verified with 4.1.2).
	 */
	@Override
	public Optional<Sample> getHeldValueAt(long id, Instant at) {
		long ms = at.toEpochMilli();
		List<Sample> samples = toSamples(call("getTimeSeries", List.of(String.valueOf(id), ms, ms + 1)));
		if (!samples.isEmpty() && samples.get(0).timestamp() == ms) {
			return Optional.of(samples.get(0));
		}
		return Optional.empty();
	}

	/** {@code {"timestamp":..,"value":..,"state":..}} or {@code null}. */
	private Sample toSample(JsonNode node) {
		if (node == null || node.isNull() || !node.has("timestamp")) {
			return null;
		}
		return new Sample(node.get("timestamp").asLong(), toValue(node.get("value")), node.path("state").asInt(0));
	}

	/** Compact time series: {@code {"timestamps":[..],"values":[..],"states":[..]}}. */
	private List<Sample> toSamples(JsonNode result) {
		JsonNode timestamps = result.path("timestamps");
		JsonNode values = result.path("values");
		JsonNode states = result.path("states");
		if (!timestamps.isArray() || !values.isArray() || timestamps.size() != values.size()) {
			throw new HistorianException("The Historian's time series has an unexpected format.");
		}
		List<Sample> samples = new ArrayList<>(timestamps.size());
		for (int i = 0; i < timestamps.size(); i++) {
			samples.add(new Sample(timestamps.get(i).asLong(), toValue(values.get(i)), states.path(i).asInt(0)));
		}
		return samples;
	}

	private static Object toValue(JsonNode value) {
		if (value == null || value.isNull()) {
			return null;
		}
		if (value.isNumber()) {
			return value.asDouble();
		}
		if (value.isBoolean()) {
			return value.asBoolean() ? 1.0 : 0.0;
		}
		return value.asString();
	}

	/**
	 * Performs a JSON-RPC call and returns the content of {@code result}.
	 *
	 * @throws HistorianException on connection, HTTP or Historian errors
	 */
	JsonNode call(String method, List<?> params) {
		Duration timeout = CallLimits.current().remaining(config.timeout());
		long id = nextId.getAndIncrement();
		Map<String, Object> request = new LinkedHashMap<>();
		request.put("id", id);
		request.put("method", method);
		request.put("params", params);
		String requestBody = json.writeValueAsString(request);

		HttpRequest httpRequest = HttpRequest.newBuilder(endpoint)
			.timeout(timeout)
			.header("Content-Type", "application/json")
			.header("Accept", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
			.build();

		log.debug("Historian call {} (id {})", method, id);
		// The timeout of the request ends with the response headers; waiting for the future also
		// limits the time for reading the body.
		CompletableFuture<HttpResponse<String>> future = http.sendAsync(httpRequest,
				HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		HttpResponse<String> response;
		try {
			response = future.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
		}
		catch (TimeoutException e) {
			future.cancel(true);
			throw notReachable(e);
		}
		catch (ExecutionException e) {
			throw notReachable(e.getCause());
		}
		catch (InterruptedException e) {
			future.cancel(true);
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

	/** Names the base URL, never the endpoint with the key. */
	private HistorianException notReachable(Throwable cause) {
		CallLimits.current().checkTime(); // the time of the tool call was up, not that of the request
		return new HistorianException("The Historian at " + config.baseUrl() + " is not reachable: "
				+ cause.getClass().getSimpleName() + (cause.getMessage() == null ? "" : " (" + cause.getMessage() + ")"),
				cause);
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
