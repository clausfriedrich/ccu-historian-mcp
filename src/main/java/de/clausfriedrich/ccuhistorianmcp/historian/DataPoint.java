package de.clausfriedrich.ccuhistorianmcp.historian;

/**
 * A data point as returned by {@code getDataPoint}. Only the fields we need are
 * mapped; all other fields of the response are ignored.
 *
 * @param idx             Historian ID (used for time series queries)
 * @param id              interface, address and parameter name
 * @param continuous      whether the value is continuous (e.g. temperature) or discrete (e.g. a switch)
 * @param historyDisabled whether recording is switched off
 * @param historyHidden   whether the data point is hidden in the Historian UI
 * @param attributes      display name, room, function, unit, etc.
 */
public record DataPoint(Long idx, DataPointId id, Boolean continuous, Boolean historyDisabled,
		Boolean historyHidden, Attributes attributes) {

	/**
	 * @param interfaceId e.g. {@code BidCos-RF}, {@code HmIP-RF}, {@code SysVar}
	 * @param address     device or channel address, e.g. {@code HEQ0123456:1}
	 * @param identifier  parameter name, e.g. {@code TEMPERATURE}
	 */
	public record DataPointId(String interfaceId, String address, String identifier) {

		/** ISE name in the form {@code Interface.Address.Parameter}, which the Historian also accepts as an ID. */
		public String iseName() {
			return interfaceId + "." + address + "." + identifier;
		}

	}

	/**
	 * Attributes of the data point.
	 * <p>
	 * {@code room} and {@code function} are not part of the JSON-RPC
	 * documentation. In version 4.1.2 they are text or {@code null}; several
	 * rooms/functions are comma-separated in one text
	 * (e.g. {@code "Batterie betrieben, Umwelt"}). {@code minimum}/{@code maximum}
	 * are numbers or {@code null} (0.0/1.0 for BOOL); they are read as
	 * {@link Object} so that other types do not cause an error.
	 */
	public record Attributes(String displayName, String room, String function, String unit, String type,
			Object minimum, Object maximum, String comment) {
	}

	/** ISE name, or {@code null} if the response contained no ID. */
	public String iseName() {
		return id == null ? null : id.iseName();
	}

	/** Display name or {@code null}. */
	public String displayName() {
		return attributes == null ? null : attributes.displayName();
	}

	/** Room (possibly several, comma-separated) or {@code null}. */
	public String room() {
		return attributes == null ? null : attributes.room();
	}

	/** Function (possibly several, comma-separated) or {@code null}. */
	public String function() {
		return attributes == null ? null : attributes.function();
	}

}
