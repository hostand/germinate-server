package jhi.germinate.server.util;

import org.jooq.*;
import org.jooq.impl.*;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

import static jhi.germinate.server.database.codegen.tables.Datasets.DATASETS;

/**
 * COUSIN: the embargo of an internal dataset (migration V4.26.12.14.100), two optional days:
 * - none: nothing changes;
 * - embargo start only: hidden (its creator and administrators only) until that day, then the state chosen;
 * - embargo end only: the state chosen until the end of that day, hidden after it;
 * - both: the state chosen from the start to the end, hidden outside.
 * Days given (new or changed): the start today or later, the end tomorrow or later and after the start. External
 * datasets have none. The state in force is that of the view view_table_datasets (dataset_state), which every reading
 * of the datasets uses; the access of the users is made again when the day changes (ApplicationListener).
 */
public class CousinDatasetEmbargo
{
	/** The datasets public now (their state in force: an embargo makes them hidden), external ones included */
	public static java.util.List<Integer> publicIds(DSLContext context)
	{
		return context.fetch("SELECT `dataset_id` FROM `view_table_datasets` WHERE `dataset_state` = 'public'").getValues(0, Integer.class);
	}

	public static final Field<java.sql.Date> START = DSL.field(DSL.name("datasets", "embargo_start"), SQLDataType.DATE);
	public static final Field<java.sql.Date> END   = DSL.field(DSL.name("datasets", "embargo_end"), SQLDataType.DATE);

	/** The id of the state in force of the datasets (table datasets): hidden (3) under embargo, else the state chosen */
	public static final String STATE_IN_FORCE_SQL = "(CASE WHEN COALESCE(`datasets`.`is_external`, 0) = 0 AND ((`datasets`.`embargo_start` IS NOT NULL AND CURDATE() < `datasets`.`embargo_start`) OR (`datasets`.`embargo_end` IS NOT NULL AND CURDATE() > `datasets`.`embargo_end`)) THEN 3 ELSE `datasets`.`dataset_state_id` END)";

	public static Field<Integer> stateInForce()
	{
		return DSL.field(STATE_IN_FORCE_SQL, SQLDataType.INTEGER);
	}

	/** A day YYYY-MM-DD, null when empty; an IllegalArgumentException when not a day */
	public static LocalDate parse(String value)
	{
		if (StringUtils.isEmpty(value))
			return null;
		try
		{
			return LocalDate.parse(value.trim().length() > 10 ? value.trim().substring(0, 10) : value.trim());
		}
		catch (DateTimeParseException e)
		{
			throw new IllegalArgumentException("Embargo dates must be YYYY-MM-DD.");
		}
	}

	/**
	 * The problem with the days given (null: none). Only the days new or changed are checked against today (one set
	 * before may be in the past by now); the end always after the start.
	 */
	public static String problem(String start, String end, LocalDate storedStart, LocalDate storedEnd)
	{
		LocalDate s;
		LocalDate e;
		try
		{
			s = parse(start);
			e = parse(end);
		}
		catch (IllegalArgumentException ex)
		{
			return ex.getMessage();
		}

		LocalDate today = LocalDate.now();
		if (s != null && !s.equals(storedStart) && s.isBefore(today))
			return "The embargo start has to be today or later.";
		if (e != null && !e.equals(storedEnd) && !e.isAfter(today))
			return "The embargo end has to be tomorrow or later.";
		if (s != null && e != null && !e.isAfter(s))
			return "The embargo end has to be after the embargo start.";
		return null;
	}

	/** The days of a dataset (none for an external one) */
	public static void write(DSLContext context, Integer datasetId, String start, String end, boolean external)
	{
		LocalDate s = external ? null : parse(start);
		LocalDate e = external ? null : parse(end);
		context.update(DATASETS)
			   .set(START, s == null ? null : java.sql.Date.valueOf(s))
			   .set(END, e == null ? null : java.sql.Date.valueOf(e))
			   .where(DATASETS.ID.eq(datasetId))
			   .execute();
	}

	/** The days stored for a dataset: [start, end], null when none */
	public static LocalDate[] read(DSLContext context, Integer datasetId)
	{
		Record2<java.sql.Date, java.sql.Date> r = context.select(START, END).from(DATASETS).where(DATASETS.ID.eq(datasetId)).fetchAny();
		if (r == null)
			return new LocalDate[]{null, null};
		return new LocalDate[]{r.value1() == null ? null : r.value1().toLocalDate(), r.value2() == null ? null : r.value2().toLocalDate()};
	}
}
