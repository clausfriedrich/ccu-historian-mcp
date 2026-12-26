package de.clausfriedrich.ccuhistorianmcp.http;

import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import de.clausfriedrich.ccuhistorianmcp.limits.RateLimiter;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Limits the requests per minute; further ones get 429 with {@code Retry-After}. Runs after
 * {@link BearerTokenFilter}, so only requests with the right token count: nobody without the
 * token can use up the limit. All clients share one limit, because behind a tunnel or reverse
 * proxy they can all come from the same address.
 */
public class RateLimitFilter implements Filter {

	static final int TOO_MANY_REQUESTS = 429;

	private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

	private final RateLimiter limiter;

	public RateLimitFilter(RateLimiter limiter) {
		this.limiter = limiter;
	}

	@Override
	public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
			throws IOException, ServletException {
		RateLimiter.Decision decision = limiter.request();
		if (decision.allowed()) {
			chain.doFilter(request, response);
			return;
		}
		if (decision.firstRefusal()) {
			log.warn("Too many requests, answering 429 until the rate drops");
		}
		refuse((HttpServletResponse) response, decision);
	}

	static void refuse(HttpServletResponse response, RateLimiter.Decision decision) throws IOException {
		response.setHeader("Retry-After", String.valueOf(decision.retryAfterSeconds()));
		response.sendError(TOO_MANY_REQUESTS, "Too many requests");
	}

}
