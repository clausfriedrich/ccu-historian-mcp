package de.clausfriedrich.ccuhistorianmcp.historian;

import java.util.Locale;
import java.util.Map;

/**
 * A data point as returned by {@code getDataPoint}. Only the fields we need are
 * mapped; all other fields of the response are ignored.
 *
 * @param idx             Historian ID (used for time series queries)
 * @param id              interface, address and parameter name
 * @param continuous      whether the value is continuous (e.g. temperature) or discrete (e.g. a switch)
 * @param historyDisabled whether recording is switched off: the Historian drops new values, the
 *                        existing history stays readable (set by the user, or by the Historian
 *                        itself when the data point disappeared from the CCU)
 * @param historyHidden   whether the data point is hidden in the Historian UI
 * @param attributes      display name, room, function, unit, etc.
 * @param historyString   whether the values are stored as text instead of numbers
 * @param managementFlags raw management flags of the Historian (bit field)
 */
public record DataPoint(Long idx, DataPointId id, Boolean continuous, Boolean historyDisabled,
		Boolean historyHidden, Attributes attributes, Boolean historyString, Integer managementFlags) {

	/** Short form without the fields that only the details are interested in. */
	public DataPoint(Long idx, DataPointId id, Boolean continuous, Boolean historyDisabled, Boolean historyHidden,
			Attributes attributes) {
		this(idx, id, continuous, historyDisabled, historyHidden, attributes, false, null);
	}

	/**
	 * Interface ID of data points that this server computes itself (virtual data points).
	 * Chosen to differ from the CCU interface names (BidCos-RF, HmIP-RF, VirtualDevices, SysVar, ...);
	 * computed data points also have negative IDs.
	 */
	public static final String COMPUTED_INTERFACE = "Computed";

	/** Whether the server computes this data point itself instead of reading it from the archive. */
	public boolean isComputed() {
		return id != null && COMPUTED_INTERFACE.equals(id.interfaceId());
	}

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
	 * {@link Object} so that other types do not cause an error. The Historian
	 * does not store the texts of ENUM values.
	 */
	public record Attributes(String displayName, String room, String function, String unit, String type,
			Object minimum, Object maximum, String comment, Object defaultValue, String paramSet, Integer tabOrder,
			Integer operations, Integer flags, String control, Object preprocType, Object preprocParam,
			Map<String, Object> custom) {

		/** Short form with the fields used by the search. */
		public Attributes(String displayName, String room, String function, String unit, String type, Object minimum,
				Object maximum, String comment) {
			this(displayName, room, function, unit, type, minimum, maximum, comment, null, null, null, null, null, null,
					null, null, null);
		}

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

	/** Unit or {@code null}. */
	public String unit() {
		return attributes == null ? null : attributes.unit();
	}

	/** Data type in upper case (e.g. {@code FLOAT}, {@code BOOL}, {@code ENUM}) or {@code null}. */
	public String type() {
		return attributes == null || attributes.type() == null ? null
				: attributes.type().toUpperCase(Locale.ROOT);
	}

	/** Whether the values are numbers (everything except text data points). */
	public boolean isNumeric() {
		return !Boolean.TRUE.equals(historyString) && !"STRING".equals(type());
	}

	/** Maximum as number or {@code null}. */
	public Double maximumValue() {
		return attributes != null && attributes.maximum() instanceof Number n ? n.doubleValue() : null;
	}

}
