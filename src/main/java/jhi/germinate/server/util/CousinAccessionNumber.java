package jhi.germinate.server.util;

import org.jooq.*;
import org.jooq.impl.DSL;

import java.util.*;
import java.util.regex.*;

/**
 * COUSIN: the search of an accession number or name written otherwise ("contains" of the table filters): without or with
 * other separators (space, hyphen, dot, underscore, slash) between its letters and numbers, and with leading zeros in the
 * number. "CGN10193", "cgn 10193" and "CGN-10193" all find "CGN 10193"; "JI2" also finds "JI0002". As the search of
 * Genesys (CousinGenesysSearch). "equals" stays exact.
 */
public class CousinAccessionNumber
{
	/** The columns of the tables with the accession number or name of a germplasm (names as in the filters, see Filter.getSafeColumn) */
	private static final Set<String> COLUMNS = Set.of("germplasm_name", "germplasm_display_name", "germplasm_number", "germplasm_gid",
			"entity_parent_name", "entity_parent_general_identifier", "parent_name", "parent_gid", "child_name", "child_gid");

	private static final String  SEPARATOR = "[\\s._/-]";
	private static final Pattern TOKEN     = Pattern.compile("(" + SEPARATOR + "*)(\\d+|[^\\d\\s._/-]+)");

	/** The condition "contains" of the column with the number written otherwise; null when there is nothing more to find */
	public static Condition contains(String column, Field<String> field, String value)
	{
		String regex = COLUMNS.contains(column) ? regex(value) : null;
		return regex == null ? null : DSL.condition("REGEXP_LIKE({0}, {1}, 'i')", field, DSL.val(regex));
	}

	/** The regular expression of a number in its ways of being written; null for a text without digits or a number alone */
	static String regex(String value)
	{
		if (value == null)
			return null;

		StringBuilder result = new StringBuilder();
		Matcher m = TOKEN.matcher(value.trim());
		int count = 0;
		boolean digits = false;
		boolean previousDigits = false;
		while (m.find())
		{
			String token = m.group(2);
			boolean number = Character.isDigit(token.charAt(0));
			digits |= number;
			boolean afterLetters = count > 0 && !previousDigits;

			if (count > 0)
				// Two numbers: only a space between them can be left out ("12-3" is not "123")
				result.append(SEPARATOR).append(previousDigits && number && !m.group(1).isBlank() ? "+" : "*");

			if (number && afterLetters)
			{
				String bare = token.replaceFirst("^0+(?=\\d)", "");
				result.append("0*").append(bare);
				// Typed with its zeros the number is whole: "JI0002" is "JI 2", not "JI 25"
				if (bare.length() < token.length())
					result.append("(?![0-9])");
			}
			else
				result.append(token.replaceAll("([^\\p{L}\\p{N}])", "\\\\$1"));

			previousDigits = number;
			count++;
		}
		return digits && count > 1 ? result.toString() : null;
	}
}
