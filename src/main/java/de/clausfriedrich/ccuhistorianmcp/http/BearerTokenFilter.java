package de.clausfriedrich.ccuhistorianmcp.http;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import de.clausfriedrich.ccuhistorianmcp.limits.RateLimiter;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Lets a request through only if it carries {@code Authorization: Bearer <token>}
 * with the configured token. Otherwise responds with 401.
 * <p>
 * The comparison takes the same time no matter where the tokens differ, so the
 * token cannot be guessed character by character from response times.
 * <p>
 * Requests without the right token have their own limit per minute; beyond it they get 429 and
 * are no longer logged one by one, so that a flood of them does not fill the log. Requests with
 * the right token are never affected by it.
 */
public class BearerTokenFilter implements Filter {

	private static final Logger log = LoggerFactory.getLogger(BearerTokenFilter.class);

	private static final String PREFIX = "Bearer ";

	private final byte[] expected;

	private final RateLimiter rejections;

	/** @param rejections limit for the requests without the right token */
	public BearerTokenFilter(String token, RateLimiter rejections) {
		if (token == null || token.isBlank()) {
			throw new IllegalArgumentException("The token must not be empty.");
		}
		this.expected = token.getBytes(StandardCharsets.UTF_8);
		this.rejections = rejections;
	}

	@Override
	public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
			throws IOException, ServletException {
		HttpServletRequest httpRequest = (HttpServletRequest) request;
		HttpServletResponse httpResponse = (HttpServletResponse) response;
		if (isAuthorized(httpRequest.getHeader("Authorization"))) {
			chain.doFilter(request, response);
			return;
		}
		RateLimiter.Decision decision = rejections.request();
		if (!decision.allowed()) {
			if (decision.firstRefusal()) {
				log.warn("Too many requests with missing or wrong bearer token, answering 429 until the rate drops");
			}
			RateLimitFilter.refuse(httpResponse, decision);
			return;
		}
		log.warn("Rejected {} {} from {}: missing or wrong bearer token", httpRequest.getMethod(),
				httpRequest.getRequestURI(), httpRequest.getRemoteAddr());
		httpResponse.setHeader("WWW-Authenticate", "Bearer realm=\"ccu-historian-mcp\"");
		httpResponse.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Missing or wrong bearer token");
	}

	boolean isAuthorized(String header) {
		if (header == null || header.length() <= PREFIX.length()
				|| !header.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
			return false;
		}
		byte[] given = header.substring(PREFIX.length()).strip().getBytes(StandardCharsets.UTF_8);
		return MessageDigest.isEqual(expected, given);
	}

}
