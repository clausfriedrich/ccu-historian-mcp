package de.clausfriedrich.ccuhistorianmcp.limits;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import de.clausfriedrich.ccuhistorianmcp.analysis.TimeRange;
import de.clausfriedrich.ccuhistorianmcp.analysis.TimeSpec;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;

class CallLimiterTest {

	private static final CallToolResult OK = CallToolResult.builder().addTextContent("ok").build();

	private static Limits limits(int days, int concurrent, Duration duration) {
		return new Limits(days, concurrent, duration, 60);
	}

	private static String text(CallToolResult result) {
		return ((TextContent) result.content().get(0)).text();
	}

	@Test
	void furtherCallsWaitForAFreeSlot() throws Exception {
		CallLimiter limiter = new CallLimiter(limits(366, 2, Duration.ofSeconds(30)));
		AtomicInteger running = new AtomicInteger();
		AtomicInteger most = new AtomicInteger();
		CountDownLatch twoRunning = new CountDownLatch(2);
		CountDownLatch finish = new CountDownLatch(1);
		try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<CallToolResult>> results = new ArrayList<>();
			for (int i = 0; i < 6; i++) {
				results.add(executor.submit(() -> limiter.run("test", () -> {
					most.accumulateAndGet(running.incrementAndGet(), Math::max);
					twoRunning.countDown();
					try {
						assertTrue(finish.await(20, TimeUnit.SECONDS));
					}
					catch (InterruptedException e) {
						throw new IllegalStateException(e);
					}
					running.decrementAndGet();
					return OK;
				})));
			}
			assertTrue(twoRunning.await(20, TimeUnit.SECONDS));
			finish.countDown();
			for (Future<CallToolResult> result : results) {
				assertEquals("ok", text(result.get()));
			}
		}
		assertEquals(2, most.get());
	}

	@Test
	void waitingEndsWithTheTimeOfTheCall() throws Exception {
		CallLimiter limiter = new CallLimiter(limits(366, 1, Duration.ofMillis(100)));
		CallToolResult outer = limiter.run("outer", () -> {
			// a second call in another thread while the only slot is taken
			try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
				return executor.submit(() -> limiter.run("inner", () -> OK)).get();
			}
			catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});
		assertTrue(outer.isError());
		assertTrue(text(outer).contains("busy"), text(outer));
	}

	@Test
	void slotIsFreeAgainAfterAFailure() {
		CallLimiter limiter = new CallLimiter(limits(366, 1, Duration.ofMillis(200)));
		assertThrows(IllegalStateException.class, () -> limiter.run("test", () -> {
			throw new IllegalStateException();
		}));
		assertEquals("ok", text(limiter.run("test", () -> OK)));
	}

	@Test
	void timeOfTheCallRunsOut() {
		CallLimiter limiter = new CallLimiter(limits(366, 1, Duration.ofMillis(50)));
		limiter.run("test", () -> {
			assertFalse(CallLimits.current().remaining(Duration.ofSeconds(30)).compareTo(Duration.ofMillis(50)) > 0);
			try {
				Thread.sleep(60);
			}
			catch (InterruptedException e) {
				throw new IllegalStateException(e);
			}
			assertThrows(CallTimeoutException.class, () -> CallLimits.current().checkTime());
			return OK;
		});
		CallLimits.current().checkTime(); // no limit outside of the call
	}

	@Test
	void rangeIsLimitedInCalendarDays() {
		CallLimiter limiter = new CallLimiter(limits(366, 1, Duration.ofSeconds(30)));
		limiter.run("test", () -> {
			CallLimits.current().checkRange(range("2024-01-01", "2025-01-01")); // leap year
			// clocks changed once more often in one direction: 366 days and one hour
			CallLimits.current().checkRange(range("2025-03-29", "2026-03-30"));
			CallLimits.current().checkRange(range("2025-10-25", "2026-10-26"));
			IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
					() -> CallLimits.current().checkRange(range("2025-01-01", "2026-01-03")));
			assertTrue(e.getMessage().contains("at most 366 days"), e.getMessage());
			return OK;
		});
		CallLimits.current().checkRange(range("2000-01-01", "2026-01-01")); // no limit outside of the call
	}

	private static TimeRange range(String begin, String end) {
		return new TimeRange(day(begin), day(end));
	}

	private static Instant day(String date) {
		return LocalDate.parse(date).atStartOfDay(TimeSpec.ZONE).toInstant();
	}

}
