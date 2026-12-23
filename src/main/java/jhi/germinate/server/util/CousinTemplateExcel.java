package jhi.germinate.server.util;

import com.google.gson.*;
import org.dhatim.fastexcel.*;

import java.io.*;
import java.math.BigDecimal;
import java.util.*;

/**
 * COUSIN: the Excel of an upload template (CousinTemplates.read), in the layout of the Germinate templates
 * (germinate-data-templates trials-data.xlsx / environmental-data.xlsx, read by TraitDataImporter / ClimateDataImporter),
 * so that it is also a valid file of the templates of earlier versions:
 * <ul>
 * <li>trials: PHENOTYPES (the traits as they are in the database: the importer then takes them, not new ones),
 * DATA (Line/Phenotype first, Rep second, the other fixed columns, then the traits by their name in the order of the
 * template), ATTRIBUTES, LOCATION (the locations of the template), TYPES; no METADATA nor COLLABORATORS (the dataset and
 * its collaborators are given on the upload page, CousinTraitDataImporter);</li>
 * <li>climate: ENVIRONMENTAL VARIABLES, DATA (Location/Climate, Date, then the climates), ATTRIBUTES, LOCATION, TYPES; no
 * METADATA nor COLLABORATORS either (CousinClimateDataImporter).</li>
 * </ul>
 * Both: TEMPLATE, hidden (the template id and name, the DATA columns as downloaded). Trials with a germplasm list:
 * GERMPLASM, hidden (its names); Line/Phenotype only takes one of them (a list), red when another is pasted.
 * In DATA: numbers only in numeric columns (within the limits of the trait), dates as text YYYY-MM-DD (Excel would store
 * a date as its serial number), the categories in a list (a hidden sheet), the locations of LOCATION in a list; a
 * required column (and Rep, and the date of climates) red where a row has data and the cell is empty, with a comment on
 * its head. All of it only helps: the importer checks again.
 */
public class CousinTemplateExcel
{
	/** The rows of DATA given the checks */
	private static final int    ROWS          = 5000;
	/** The hidden sheet of the template (its id, name and DATA columns) */
	public static final String  TEMPLATE_SHEET = "TEMPLATE";
	private static final int    LOCATION_ROWS = 1000;
	private static final String RED_FILL      = "FFC7CE";
	private static final String RED_TEXT      = "9C0006";
	/** The library writes rules and messages as they are, unescaped in the XML: no < or & in them, no names of the user */
	private static final String TITLE         = "Invalid value";
	private static final String DATE_RULE     = "AND(LEN(%1$s)=10,MID(%1$s,5,1)=\"-\",MID(%1$s,8,1)=\"-\",ISNUMBER(--SUBSTITUTE(%1$s,\"-\",\"\")))";

	private static final List<String> TRAIT_HEADERS   = List.of("Name", "Short Name", "Description", "Data Type", "Unit Name", "Unit Abbreviation", "Unit Descriptions", "Trait categories (comma separated)", "Min (only for numeric traits)", "Max (only for numeric traits)", "Set size", "Is timeseries");
	private static final List<String> CLIMATE_HEADERS = List.of("Name", "Short Name", "Description", "Data Type", "Unit Name", "Unit Abbreviation", "Unit Descriptions", "Trait categories (comma separated)", "Min (only for numeric climates)", "Max (only for numeric climates)");
	private static final List<String> LOCATION_HEADERS = List.of("Name", "Short name", "Country", "Elevation", "Latitude", "Longitude");

	@SuppressWarnings("unchecked")
	public static void write(Map<String, Object> template, OutputStream out)
		throws IOException
	{
		boolean trials = CousinTemplates.TRIALS.equals(template.get("datasetType"));
		List<Map<String, Object>> items = (List<Map<String, Object>>) template.get("items");
		List<Map<String, Object>> locations = (List<Map<String, Object>>) template.get("locations");
		List<String[]> germplasmNames = (List<String[]>) template.get("germplasmNames");

		Workbook wb = new Workbook(out, "Germinate", "1.0");
		// The dataset and its collaborators are given on the upload page: no METADATA nor COLLABORATORS
		Worksheet variables = wb.newWorksheet(trials ? "PHENOTYPES" : "ENVIRONMENTAL VARIABLES");
		Worksheet data = wb.newWorksheet("DATA");
		head(wb.newWorksheet("ATTRIBUTES"), List.of("Attribute", "Type", "Value"));
		Worksheet location = wb.newWorksheet("LOCATION");
		Worksheet types = wb.newWorksheet("TYPES");
		Worksheet lists = wb.newWorksheet("LISTS");
		lists.setVisibilityState(VisibilityState.HIDDEN);
		// The germplasm of the list of the template (none: a template saved before the lists, any germplasm)
		Range germplasmList = null;
		if (trials && germplasmNames != null && !germplasmNames.isEmpty())
		{
			Worksheet germplasm = wb.newWorksheet("GERMPLASM");
			germplasm.setVisibilityState(VisibilityState.HIDDEN);
			germplasm.value(0, 0, "Germplasm");
			for (int g = 0; g < germplasmNames.size(); g++)
				germplasm.value(g + 1, 0, germplasmNames.get(g)[0]);
			germplasmList = germplasm.range(1, 0, germplasmNames.size(), 0);
		}

		// The variables as they are in the database
		head(variables, trials ? TRAIT_HEADERS : CLIMATE_HEADERS);
		int r = 1;
		for (Map<String, Object> item : items)
		{
			Map<String, Object> restrictions = (Map<String, Object>) item.get("restrictions");
			text(variables, r, 0, item.get("name"));
			text(variables, r, 1, item.get("shortName"));
			text(variables, r, 2, item.get("description"));
			text(variables, r, 3, item.get("datatype"));
			text(variables, r, 4, item.get("unitName"));
			text(variables, r, 5, item.get("unitAbbreviation"));
			text(variables, r, 6, item.get("unitDescription"));
			if (restrictions != null && restrictions.get("categories") != null)
				variables.value(r, 7, new Gson().toJson(restrictions.get("categories")));
			number(variables, r, 8, restrictions == null ? null : restrictions.get("min"));
			number(variables, r, 9, restrictions == null ? null : restrictions.get("max"));
			if (trials)
			{
				number(variables, r, 10, item.get("setSize"));
				if (Boolean.TRUE.equals(item.get("isTimeseries")))
					variables.value(r, 11, "true");
			}
			r++;
		}
		int variableColumns = trials ? TRAIT_HEADERS.size() : CLIMATE_HEADERS.size();
		widths(variables, variableColumns, 22);
		lockDataTypes(variables, variableColumns, r - 1);

		// The locations of the template
		head(location, LOCATION_HEADERS);
		r = 1;
		for (Map<String, Object> l : locations)
		{
			text(location, r, 0, l.get("locationName"));
			text(location, r, 1, l.get("locationNameShort"));
			text(location, r, 2, l.get("countryCode"));
			number(location, r, 3, l.get("elevation"));
			number(location, r, 4, l.get("latitude"));
			number(location, r, 5, l.get("longitude"));
			r++;
		}
		widths(location, LOCATION_HEADERS.size(), 18);
		Range locationNames = location.range(1, 0, LOCATION_ROWS, 0);

		head(types, List.of("Possible data types"));
		List<String> typeNames = List.of("numeric", "date", "text", "categorical");
		for (int i = 0; i < typeNames.size(); i++)
			types.value(i + 1, 0, typeNames.get(i));

		// DATA: the fixed columns, then the variables
		List<String> headers = new ArrayList<>();
		if (trials)
		{
			boolean located = !locations.isEmpty();
			headers.add("Line/Phenotype");
			headers.add("Rep");
			if (on(template, "hasBlock"))
				headers.add("Block");
			if (on(template, "hasRow"))
				headers.add("Row");
			if (on(template, "hasColumn"))
				headers.add("Column");
			headers.add("Treatment");
			headers.add("Location");
			if (located && on(template, "hasLatitude"))
				headers.add("Latitude");
			if (located && on(template, "hasLongitude"))
				headers.add("Longitude");
			if (located && on(template, "hasElevation"))
				headers.add("Elevation");
		}
		else
		{
			headers.add("Location/Climate");
			headers.add("Date");
		}
		int fixedCount = headers.size();
		items.forEach(item -> headers.add((String) item.get("name")));
		head(data, headers);
		widths(data, headers.size(), 16);

		// Hidden: the template and the DATA columns as downloaded (the upload page says which were removed or renamed)
		Worksheet info = wb.newWorksheet(TEMPLATE_SHEET);
		info.setVisibilityState(VisibilityState.HIDDEN);
		text(info, 0, 0, "Template id");
		number(info, 0, 1, template.get("templateId"));
		text(info, 1, 0, "Template name");
		text(info, 1, 1, template.get("name"));
		text(info, 2, 0, "DATA columns");
		for (int c = 0; c < headers.size(); c++)
			text(info, 2, c + 1, headers.get(c));
		data.freezePane(1, 1);

		for (int c = 0; c < fixedCount; c++)
		{
			String name = headers.get(c);
			switch (name)
			{
				case "Line/Phenotype":
					if (germplasmList != null)
					{
						data.range(1, c, ROWS, c).validateWithList(germplasmList).allowBlank(true).errorStyle(DataValidationErrorStyle.STOP).showErrorMessage(true).errorTitle(TITLE).error("A germplasm of the list of the template.");
						// Pasted values pass the list by: red when not one of it
						data.range(1, c, ROWS, c).style().fillColor(RED_FILL).fontColor(RED_TEXT)
							.set(new ConditionalFormattingExpressionRule("AND(LEN(" + column(c) + "2)>0,COUNTIF(GERMPLASM!$A$2:$A$" + (germplasmNames.size() + 1) + "," + column(c) + "2)=0)", true));
						data.comment(0, c, "One of the germplasm of the list of the template.");
					}
					break;
				case "Rep":
					required(data, c, "Required: fill in the rep of every row.");
					break;
				case "Row":
				case "Column":
					check(data, c, "AND(ISNUMBER(%1$s),%1$s=INT(%1$s))", name, "A whole number.");
					break;
				case "Latitude":
				case "Longitude":
				case "Elevation":
					check(data, c, "ISNUMBER(%1$s)", name, "A number.");
					break;
				// Kept for the importer (a column it requires), always empty: hidden, any value refused
				case "Treatment":
					data.hideColumn(c);
					check(data, c, "LEN(%1$s)=0", name, "Leave empty.");
					break;
				case "Block":
					check(data, c, "NOT(LEN(%1$s)>10)", name, "At most 10 characters.");
					break;
				case "Location":
				case "Location/Climate":
					data.range(1, c, ROWS, c).validateWithList(locationNames).allowBlank(true).errorStyle(DataValidationErrorStyle.STOP).showErrorMessage(true).errorTitle(TITLE).error("A location of the LOCATION sheet.");
					break;
				case "Date":
					dateColumn(data, c, name);
					required(data, c, "Required: fill in the date of every row (YYYY-MM-DD).");
					break;
				default:
			}
		}

		int list = 0;
		for (int i = 0; i < items.size(); i++)
		{
			Map<String, Object> item = items.get(i);
			Map<String, Object> restrictions = (Map<String, Object>) item.get("restrictions");
			int c = fixedCount + i;
			String name = (String) item.get("name");
			String datatype = (String) item.get("datatype");
			if ("numeric".equals(datatype))
				numberColumn(data, c, name, restrictions == null ? null : toNumber(restrictions.get("min")), restrictions == null ? null : toNumber(restrictions.get("max")));
			else if ("date".equals(datatype))
				dateColumn(data, c, name);
			else if ("categorical".equals(datatype) && restrictions != null && restrictions.get("categories") instanceof List<?> rows && !rows.isEmpty() && rows.get(0) instanceof List<?> categories && !categories.isEmpty())
			{
				lists.value(0, list, name);
				for (int k = 0; k < categories.size(); k++)
					lists.value(k + 1, list, String.valueOf(categories.get(k)));
				data.range(1, c, ROWS, c).validateWithList(lists.range(1, list, categories.size(), list)).allowBlank(true).errorStyle(DataValidationErrorStyle.STOP).showErrorMessage(true).errorTitle(TITLE).error("One of the categories of the list.");
				list++;
			}
			if (Boolean.TRUE.equals(item.get("required")))
				required(data, c, "Required: fill in a value in every row.");
		}

		// Opened on the DATA sheet (the second one)
		wb.setActiveTab(1);
		wb.finish();
	}

	/** The Data Type column (D) of the variables sheet locked, to be seen only (they are those of the database): the sheet
	 * protected with a password nobody gets, every other column (rows written and empty ones) left editable */
	private static void lockDataTypes(Worksheet variables, int columns, int lastRow)
	{
		for (int c = 0; c < columns; c++)
		{
			if (c == 3)
				continue;
			variables.style(c).protectionOption(ProtectionOption.LOCKED, false).set();
			if (lastRow >= 1)
				variables.range(1, c, lastRow, c).style().protectionOption(ProtectionOption.LOCKED, false).set();
		}
		variables.protect(UUID.randomUUID().toString());
	}

	private static boolean on(Map<String, Object> template, String flag)
	{
		return !Boolean.FALSE.equals(template.get(flag));
	}

	/** Red where the row has data (its first cell) and this cell is empty; the message as a comment of the head */
	private static void required(Worksheet data, int c, String message)
	{
		String cell = column(c) + "2";
		data.range(1, c, ROWS, c).style().fillColor(RED_FILL).fontColor(RED_TEXT).set(new ConditionalFormattingExpressionRule("AND(LEN($A2)>0,LEN(" + cell + ")=0)", true));
		data.comment(0, c, message);
	}

	private static void check(Worksheet data, int c, String rule, String title, String error)
	{
		data.range(1, c, ROWS, c).validateWithFormula(String.format(rule, column(c) + "2")).allowBlank(true).errorStyle(DataValidationErrorStyle.STOP).showErrorMessage(true).errorTitle(TITLE).error(error);
	}

	private static void dateColumn(Worksheet data, int c, String name)
	{
		data.style(c).format("@").set();
		check(data, c, DATE_RULE, name, "A date as text: YYYY-MM-DD.");
	}

	private static void numberColumn(Worksheet data, int c, String name, BigDecimal min, BigDecimal max)
	{
		String rule = "ISNUMBER(%1$s)";
		String error = "A number.";
		if (min != null && max != null)
		{
			rule = "AND(ISNUMBER(%1$s),%1$s>=" + min.toPlainString() + ",NOT(%1$s>" + max.toPlainString() + "))";
			error = "A number from " + min.toPlainString() + " to " + max.toPlainString() + ".";
		}
		else if (min != null)
		{
			rule = "AND(ISNUMBER(%1$s),%1$s>=" + min.toPlainString() + ")";
			error = "A number of at least " + min.toPlainString() + ".";
		}
		else if (max != null)
		{
			rule = "AND(ISNUMBER(%1$s),NOT(%1$s>" + max.toPlainString() + "))";
			error = "A number of at most " + max.toPlainString() + ".";
		}
		check(data, c, rule, name, error);
	}

	private static void head(Worksheet ws, List<String> headers)
	{
		for (int c = 0; c < headers.size(); c++)
		{
			ws.value(0, c, headers.get(c));
			ws.style(0, c).bold().set();
		}
	}

	private static void widths(Worksheet ws, int count, double width)
	{
		for (int c = 0; c < count; c++)
			ws.width(c, width);
	}

	private static void text(Worksheet ws, int r, int c, Object value)
	{
		if (value != null && !String.valueOf(value).isEmpty())
			ws.value(r, c, String.valueOf(value));
	}

	private static void number(Worksheet ws, int r, int c, Object value)
	{
		BigDecimal number = toNumber(value);
		if (number != null)
			ws.value(r, c, number);
	}

	/** Without trailing zeros: the importer compares the numbers it reads with those of the database */
	private static BigDecimal toNumber(Object value)
	{
		if (value == null)
			return null;
		try
		{
			BigDecimal result = value instanceof BigDecimal b ? b : new BigDecimal(String.valueOf(value));
			result = result.stripTrailingZeros();
			return result.scale() < 0 ? result.setScale(0) : result;
		}
		catch (NumberFormatException e)
		{
			return null;
		}
	}

	/** A, B, ..., Z, AA, ... */
	private static String column(int index)
	{
		StringBuilder result = new StringBuilder();
		for (int i = index + 1; i > 0; i = (i - 1) / 26)
			result.insert(0, (char) ('A' + (i - 1) % 26));
		return result.toString();
	}
}
