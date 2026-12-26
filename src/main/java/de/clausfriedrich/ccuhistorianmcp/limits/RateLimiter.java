package de.clausfriedrich.ccuhistorianmcp.limits;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Allows a number of requests in any period of one minute. Refused requests do not count. */
public final class RateLimiter {

	private static final long MINUTE = TimeUnit.MINUTES.toNanos(1);

	private final int perMinute;

	private final LongSupplier nanoTime;

	/** Times of the allowed requests of the last minute, oldest first. */
	private final Deque<Long> allowed = new ArrayDeque<>();

	private boolean refusing;

	public RateLimiter(int perMinute) {
		this(perMinute, System::nanoTime);
	}

	RateLimiter(int perMinute, LongSupplier nanoTime) {
		this.perMinute = perMinute;
		this.nanoTime = nanoTime;
	}

	/**
	 * @param allowed           whether the request may proceed
	 * @param retryAfterSeconds when the next request will be allowed; 0 if this one is
	 * @param firstRefusal      first refused request after an allowed one, so that a flood of
	 *                          requests is logged only once
	 */
	public record Decision(boolean allowed, long retryAfterSeconds, boolean firstRefusal) {
	}

	public synchronized Decision request() {
		long now = nanoTime.getAsLong();
		while (!allowed.isEmpty() && now - allowed.peekFirst() >= MINUTE) {
			allowed.removeFirst();
		}
		if (allowed.size() < perMinute) {
			allowed.addLast(now);
			refusing = false;
			return new Decision(true, 0, false);
		}
		boolean first = !refusing;
		refusing = true;
		long wait = MINUTE - (now - allowed.peekFirst());
		return new Decision(false, Math.ceilDiv(wait, TimeUnit.SECONDS.toNanos(1)), first);
	}

}
