package de.clausfriedrich.ccuhistorianmcp.analysis;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Interval length such as {@code 15m}, {@code 1h}, {@code 1d}, {@code 1w} or
 * {@code 1mo}, and splitting of a time range into such intervals.
 * <p>
 * Intervals follow local time ({@link TimeSpec#ZONE}): days start at local
 * midnight (23 or 25 hours on clock changes), weeks on Monday, months on the
 * 1st. Minute and hour intervals are aligned to the start of the local day in
 * which the range begins. The first and last interval are cut to the range.
 *
 * @param amount number of units, at least 1
 * @param unit   unit
 */
public record IntervalSpec(int amount, Unit unit) {

	public enum Unit {
		MINUTE, HOUR, DAY, WEEK, MONTH
	}

	public static final String FORMATS = "a number with unit m (minutes), h (hours), d (days), w (weeks) or "
			+ "mo (months), e.g. '15m', '1h', '1d'";

	private static final Pattern PATTERN = Pattern.compile("(\\d{1,4})\\s*(m|min|h|d|w|mo)");

	public IntervalSpec {
		if (amount < 1) {
			throw new IllegalArgumentException("The interval must be at least 1.");
		}
	}

	/**
	 * @throws IllegalArgumentException if the text cannot be parsed
	 */
	public static IntervalSpec parse(String text) {
		String t = text == null ? "" : text.strip().toLowerCase(Locale.ROOT);
		Matcher m = PATTERN.matcher(t);
		if (!m.matches()) {
			throw new IllegalArgumentException("Invalid interval '" + text + "'. Allowed: " + FORMATS + ".");
		}
		int amount = Integer.parseInt(m.group(1));
		Unit unit = switch (m.group(2)) {
			case "m", "min" -> Unit.MINUTE;
			case "h" -> Unit.HOUR;
			case "d" -> Unit.DAY;
			case "w" -> Unit.WEEK;
			case "mo" -> Unit.MONTH;
			default -> throw new IllegalStateException();
		};
		return new IntervalSpec(amount, unit);
	}

	/** Text form, e.g. {@code 15m}. */
	@Override
	public String toString() {
		return amount + switch (unit) {
			case MINUTE -> "m";
			case HOUR -> "h";
			case DAY -> "d";
			case WEEK -> "w";
			case MONTH -> "mo";
		};
	}

	/**
	 * Splits the range into intervals.
	 *
	 * @param maxIntervals upper limit
	 * @throws IllegalArgumentException if more than {@code maxIntervals} intervals would result
	 */
	public List<TimeRange> split(TimeRange range, int maxIntervals) {
		List<TimeRange> result = new ArrayList<>();
		ZonedDateTime begin = range.begin().atZone(TimeSpec.ZONE);
		LocalDate day = begin.toLocalDate();
		Instant end = range.end();

		// boundary k: start of interval k, computed from an anchor (no accumulated drift)
		ZonedDateTime anchor = switch (unit) {
			case MINUTE, HOUR, DAY -> day.atStartOfDay(TimeSpec.ZONE);
			case WEEK -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay(TimeSpec.ZONE);
			case MONTH -> day.withDayOfMonth(1).atStartOfDay(TimeSpec.ZONE);
		};
		long k = 0;
		if (unit == Unit.MINUTE || unit == Unit.HOUR) {
			// jump directly to the boundary at or before the begin
			long step = fixedStep().toMillis();
			k = (range.begin().toEpochMilli() - anchor.toInstant().toEpochMilli()) / step;
		}
		Instant start = boundary(anchor, k);
		while (start.isBefore(end)) {
			Instant next = boundary(anchor, k + 1);
			if (next.isAfter(range.begin())) {
				if (result.size() >= maxIntervals) {
					throw new IllegalArgumentException("The interval '" + this + "' splits the range into more than "
							+ maxIntervals + " intervals. Use a larger interval or a shorter range.");
				}
				Instant b = start.isBefore(range.begin()) ? range.begin() : start;
				Instant e = next.isAfter(end) ? end : next;
				result.add(new TimeRange(b, e));
			}
			start = next;
			k++;
		}
		return result;
	}

	private Duration fixedStep() {
		return unit == Unit.MINUTE ? Duration.ofMinutes(amount) : Duration.ofHours(amount);
	}

	private Instant boundary(ZonedDateTime anchor, long k) {
		return switch (unit) {
			case MINUTE, HOUR -> anchor.toInstant().plus(fixedStep().multipliedBy(k));
			case DAY -> anchor.toLocalDate().plusDays(k * amount).atStartOfDay(TimeSpec.ZONE).toInstant();
			case WEEK -> anchor.toLocalDate().plusWeeks(k * amount).atStartOfDay(TimeSpec.ZONE).toInstant();
			case MONTH -> anchor.toLocalDate().plusMonths(k * amount).atStartOfDay(TimeSpec.ZONE).toInstant();
		};
	}

}
