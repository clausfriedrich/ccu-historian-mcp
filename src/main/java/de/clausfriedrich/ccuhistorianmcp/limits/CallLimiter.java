package de.clausfriedrich.ccuhistorianmcp.limits;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Runs only a limited number of tool calls at the same time and gives each a limited time.
 * Further calls wait in order of arrival, because Claude often sends several calls at once.
 */
public final class CallLimiter {

	private static final Logger log = LoggerFactory.getLogger(CallLimiter.class);

	private final Limits limits;

	private final Semaphore slots;

	public CallLimiter(Limits limits) {
		this.limits = limits;
		this.slots = new Semaphore(limits.concurrentCalls(), true);
	}

	/** The same tool, with its calls limited. */
	public SyncToolSpecification limit(SyncToolSpecification tool) {
		return SyncToolSpecification.builder()
			.tool(tool.tool())
			.callHandler((exchange, request) -> run(tool.tool().name(),
					() -> tool.callHandler().apply(exchange, request)))
			.build();
	}

	CallToolResult run(String toolName, Supplier<CallToolResult> call) {
		long nanos = limits.callDuration().toNanos();
		long deadline = System.nanoTime() + nanos;
		try {
			if (!slots.tryAcquire(nanos, TimeUnit.NANOSECONDS)) {
				log.warn("{}: no free slot within {} s", toolName, limits.callDuration().toSeconds());
				return error("The server is busy with other calls. Please try again later.");
			}
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return error("The call was interrupted.");
		}
		try {
			return ScopedValue.where(CallLimits.CURRENT, new CallLimits(limits, deadline)).call(call::get);
		}
		finally {
			slots.release();
		}
	}

	private static CallToolResult error(String message) {
		return CallToolResult.builder().isError(true).addTextContent(message).build();
	}

}
