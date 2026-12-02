package de.clausfriedrich.ccuhistorianmcp.historian;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/**
 * Connection settings for the CCU-Historian.
 * <p>
 * Values come exclusively from environment variables, so that no addresses or
 * keys end up in the (public) repository:
 * <ul>
 * <li>{@code HISTORIAN_URL} (required), e.g. {@code http://192.168.1.10:8082}</li>
 * <li>{@code HISTORIAN_API_KEY} (optional), needed when {@code webServer.apiKeys}
 * is set in the Historian configuration</li>
 * </ul>
 *
 * @param baseUrl base URL of the Historian without a trailing slash
 * @param apiKey  API key or {@code null}
 * @param timeout time limit per request
 */
public record HistorianConfig(URI baseUrl, String apiKey, Duration timeout) {

	public static final String ENV_URL = "HISTORIAN_URL";
	public static final String ENV_API_KEY = "HISTORIAN_API_KEY";

	public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

	public HistorianConfig {
		if (baseUrl == null) {
			throw new IllegalArgumentException("The Historian base URL is missing.");
		}
		if (timeout == null) {
			timeout = DEFAULT_TIMEOUT;
		}
		if (apiKey != null && apiKey.isBlank()) {
			apiKey = null;
		}
	}

	/**
	 * Reads the configuration from the given environment variables.
	 * (Passed in instead of calling {@code System.getenv()} directly, to keep it testable.)
	 *
	 * @throws IllegalArgumentException if {@code HISTORIAN_URL} is missing or invalid
	 */
	public static HistorianConfig fromEnvironment(Map<String, String> env) {
		String url = env.get(ENV_URL);
		if (url == null || url.isBlank()) {
			throw new IllegalArgumentException(
					"Environment variable " + ENV_URL + " is not set (example: http://192.168.1.10:8082).");
		}
		return new HistorianConfig(parseBaseUrl(url.strip()), env.get(ENV_API_KEY), DEFAULT_TIMEOUT);
	}

	static URI parseBaseUrl(String url) {
		while (url.endsWith("/")) {
			url = url.substring(0, url.length() - 1);
		}
		URI uri;
		try {
			uri = new URI(url);
		}
		catch (URISyntaxException e) {
			throw new IllegalArgumentException(ENV_URL + " is not a valid URL: " + e.getMessage(), e);
		}
		String scheme = uri.getScheme();
		if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
			throw new IllegalArgumentException(ENV_URL + " must start with http:// or https://.");
		}
		if (uri.getHost() == null) {
			throw new IllegalArgumentException(ENV_URL + " contains no host name.");
		}
		if (uri.getQuery() != null || uri.getFragment() != null) {
			throw new IllegalArgumentException(
					ENV_URL + " must not contain query parameters (?...) or a fragment (#...).");
		}
		return uri;
	}

	/** URL of the JSON-RPC interface, with the API key as parameter {@code k} if set. */
	URI jsonRpcEndpoint() {
		String endpoint = baseUrl + "/query/jsonrpc.gy";
		if (apiKey != null) {
			endpoint += "?k=" + URLEncoder.encode(apiKey, StandardCharsets.UTF_8);
		}
		return URI.create(endpoint);
	}

	/** Never print the key in logs or error messages. */
	@Override
	public String toString() {
		return "HistorianConfig[baseUrl=" + baseUrl + ", apiKey=" + (apiKey == null ? "not set" : "***")
				+ ", timeout=" + timeout + "]";
	}

}
