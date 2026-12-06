package de.clausfriedrich.ccuhistorianmcp.analysis;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses and formats time specifications. All local times (days, "today",
 * times without offset) refer to {@link #ZONE}.
 * <p>
 * Accepted forms:
 * <ul>
 * <li>ISO 8601 with offset: {@code 2026-12-04T22:00:00+01:00}, {@code 2026-12-04T21:00:00Z}</li>
 * <li>ISO 8601 without offset (local time): {@code 2026-12-04T22:00}</li>
 * <li>a date (start of that local day): {@code 2026-12-04}</li>
 * <li>{@code now}, {@code today} (start of the current local day), {@code yesterday}, {@code tomorrow}</li>
 * <li>relative to now: {@code -30m}, {@code -12h}, {@code -7d}, {@code -2w}; days and weeks
 * are calendar days in local time (a day across a clock change has 23 or 25 hours)</li>
 * <li>relative to a day, in local clock time: {@code yesterday+18h}, {@code today+8h},
 * {@code today-7d}</li>
 * </ul>
 */
public final class TimeSpec {

	/** Time zone of the CCU; days start at local midnight. */
	public static final ZoneId ZONE = ZoneId.of("Europe/Berlin");

	/** Short description of the accepted forms, for tool descriptions and error messages. */
	public static final String FORMATS = "ISO 8601 with offset (e.g. '2026-12-04T22:00:00+01:00'), a date "
			+ "('2026-12-04' = start of that day), 'now', 'today', 'yesterday', 'tomorrow', relative to now "
			+ "('-30m', '-12h', '-7d', '-2w') or relative to a day in local clock time "
			+ "('yesterday+18h' = 18:00 yesterday, 'today+8h', 'today-7d'). Times after now only for "
			+ "computed data points (negative IDs, e.g. astronomy)";

	/** Optional anchor, optional signed offset: "-12h", "today", "yesterday+18h", "today-1d", "tomorrow+6h". */
	private static final Pattern RELATIVE = Pattern
		.compile("(now|today|yesterday|tomorrow)?\\s*(([+-])\\s*(\\d{1,9})\\s*(m|min|h|d|w))?");

	private TimeSpec() {
	}

	/**
	 * @param text time specification
	 * @param now  current time
	 * @throws IllegalArgumentException if the text cannot be parsed
	 */
	public static Instant parse(String text, Instant now) {
		if (text == null || text.isBlank()) {
			throw new IllegalArgumentException("Empty time specification. Allowed: " + FORMATS + ".");
		}
		String t = text.strip();
		String lower = t.toLowerCase(Locale.ROOT);
		Matcher m = RELATIVE.matcher(lower);
		if (m.matches() && (m.group(1) != null || m.group(2) != null)) {
			ZonedDateTime base = switch (m.group(1) == null ? "now" : m.group(1)) {
				case "today" -> now.atZone(ZONE).toLocalDate().atStartOfDay(ZONE);
				case "yesterday" -> now.atZone(ZONE).toLocalDate().minusDays(1).atStartOfDay(ZONE);
				case "tomorrow" -> now.atZone(ZONE).toLocalDate().plusDays(1).atStartOfDay(ZONE);
				default -> now.atZone(ZONE);
			};
			if (m.group(2) == null) {
				return base.toInstant();
			}
			long amount = Long.parseLong(m.group(4));
			if ("-".equals(m.group(3))) {
				amount = -amount;
			}
			if (m.group(1) == null || m.group(1).equals("now")) {
				// relative to now: minutes and hours are exact durations, days and weeks calendar days
				return switch (m.group(5)) {
					case "m", "min" -> base.plusMinutes(amount).toInstant();
					case "h" -> base.plusHours(amount).toInstant();
					case "d" -> base.plusDays(amount).toInstant();
					case "w" -> base.plusWeeks(amount).toInstant();
					default -> throw new IllegalStateException();
				};
			}
			// relative to a day: local clock time, so 'yesterday+18h' is 18:00 even on clock change days
			LocalDateTime local = base.toLocalDateTime();
			local = switch (m.group(5)) {
				case "m", "min" -> local.plusMinutes(amount);
				case "h" -> local.plusHours(amount);
				case "d" -> local.plusDays(amount);
				case "w" -> local.plusWeeks(amount);
				default -> throw new IllegalStateException();
			};
			return local.atZone(ZONE).toInstant();
		}
		try {
			return OffsetDateTime.parse(t).toInstant();
		}
		catch (DateTimeParseException e) {
			// try the next form
		}
		try {
			return LocalDateTime.parse(t).atZone(ZONE).toInstant();
		}
		catch (DateTimeParseException e) {
			// try the next form
		}
		try {
			return LocalDate.parse(t).atStartOfDay(ZONE).toInstant();
		}
		catch (DateTimeParseException e) {
			throw new IllegalArgumentException("Invalid time '" + t + "'. Allowed: " + FORMATS + ".");
		}
	}

	/**
	 * Parses begin and end. The end defaults to now and is capped at now, because
	 * the archive has no future values.
	 */
	public static TimeRange parseRange(String begin, String end, Instant now) {
		return parseRange(begin, end, now, now);
	}

	/**
	 * Parses begin and end. The end defaults to now and is capped at {@code latestEnd}
	 * (now for archived data, later for data points computed ahead, e.g. astronomy).
	 */
	public static TimeRange parseRange(String begin, String end, Instant now, Instant latestEnd) {
		Instant b = parse(begin, now);
		Instant e = (end == null || end.isBlank()) ? now : parse(end, now);
		if (e.isAfter(latestEnd)) {
			e = latestEnd;
		}
		if (!b.isBefore(e)) {
			throw new IllegalArgumentException("The begin (" + format(b) + ") must be before the end (" + format(e)
					+ (latestEnd.equals(now) ? "; the end is at most now)."
							: "; the end is at most " + format(latestEnd) + " and defaults to now)."));
		}
		return new TimeRange(b, e);
	}

	/** ISO 8601 with offset in local time, e.g. {@code 2026-12-05T03:12:00+01:00}. */
	public static String format(Instant instant) {
		return OffsetDateTime.ofInstant(instant, ZONE).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
	}

	public static String format(long epochMillis) {
		return format(Instant.ofEpochMilli(epochMillis));
	}

}
