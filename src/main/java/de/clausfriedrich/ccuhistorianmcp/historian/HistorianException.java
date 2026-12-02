package de.clausfriedrich.ccuhistorianmcp.historian;

/**
 * Failure while talking to the CCU-Historian: not reachable, HTTP error,
 * unreadable response, or an error reported by the Historian itself.
 * The message is worded so that it can be passed on to Claude as is.
 */
public class HistorianException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public HistorianException(String message) {
		super(message);
	}

	public HistorianException(String message, Throwable cause) {
		super(message, cause);
	}

}
