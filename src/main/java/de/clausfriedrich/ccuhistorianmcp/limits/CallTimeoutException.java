package de.clausfriedrich.ccuhistorianmcp.limits;

import de.clausfriedrich.ccuhistorianmcp.historian.HistorianException;

/** A tool call has used up its time, see {@link Limits#callDuration()}. */
public class CallTimeoutException extends HistorianException {

	private static final long serialVersionUID = 1L;

	public CallTimeoutException(String message) {
		super(message);
	}

}
