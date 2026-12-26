package de.clausfriedrich.ccuhistorianmcp.historian;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;

import com.sun.net.httpserver.HttpServer;

/**
 * Minimal stand-in for the CCU-Historian in tests: a local HTTP server that
 * answers {@code /query/jsonrpc.gy} with a preset response and remembers the
 * last request.
 */
final class FakeHistorian implements AutoCloseable {

	private final HttpServer server;

	private volatile int status = 200;

	private volatile String responseBody = "{}";

	private volatile String location;

	private volatile long bodyDelayMillis;

	volatile String lastMethod;

	volatile String lastQuery;

	volatile String lastContentType;

	volatile String lastBody;

	FakeHistorian() {
		try {
			server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		server.createContext("/query/jsonrpc.gy", exchange -> {
			lastMethod = exchange.getRequestMethod();
			lastQuery = exchange.getRequestURI().getRawQuery();
			lastContentType = exchange.getRequestHeaders().getFirst("Content-Type");
			try (InputStream in = exchange.getRequestBody()) {
				lastBody = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			}
			byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().set("Content-Type", "application/json");
			if (location != null) {
				exchange.getResponseHeaders().set("Location", location);
			}
			exchange.sendResponseHeaders(status, bytes.length);
			try (OutputStream out = exchange.getResponseBody()) {
				out.flush(); // headers first, then the delayed body
				Thread.sleep(bodyDelayMillis);
				out.write(bytes);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		});
		server.start();
	}

	FakeHistorian respond(int status, String body) {
		this.status = status;
		this.responseBody = body;
		return this;
	}

	/** Sends the response headers at once, but the body only after this time. */
	FakeHistorian delayBody(long millis) {
		this.bodyDelayMillis = millis;
		return this;
	}

	FakeHistorian redirect(int status, String location) {
		this.status = status;
		this.responseBody = "";
		this.location = location;
		return this;
	}

	URI baseUrl() {
		return URI.create("http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort());
	}

	static String resource(String name) {
		try (InputStream in = FakeHistorian.class.getResourceAsStream("/" + name)) {
			if (in == null) {
				throw new IllegalStateException("Test resource missing: " + name);
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	@Override
	public void close() {
		server.stop(0);
	}

}
