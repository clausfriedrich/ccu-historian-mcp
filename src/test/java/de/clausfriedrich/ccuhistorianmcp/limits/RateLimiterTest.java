package de.clausfriedrich.ccuhistorianmcp.limits;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import de.clausfriedrich.ccuhistorianmcp.limits.RateLimiter.Decision;

class RateLimiterTest {

	private final AtomicLong now = new AtomicLong(-5); // nanoTime may be negative

	private final RateLimiter limiter = new RateLimiter(2, now::get);

	private void seconds(long seconds) {
		now.addAndGet(TimeUnit.SECONDS.toNanos(seconds));
	}

	@Test
	void refusesBeyondTheLimitAndAllowsAgainAfterAMinute() {
		assertTrue(limiter.request().allowed());
		seconds(20);
		assertTrue(limiter.request().allowed());
		assertEquals(new Decision(false, 40, true), limiter.request());
		seconds(39);
		assertEquals(new Decision(false, 1, false), limiter.request(), "logged only once");
		seconds(1);
		assertTrue(limiter.request().allowed(), "the first request is a minute old");
		assertEquals(new Decision(false, 20, true), limiter.request());
	}

}
