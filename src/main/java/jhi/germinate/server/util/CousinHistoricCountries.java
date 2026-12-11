package jhi.germinate.server.util;

import org.jooq.*;
import org.jooq.impl.*;

import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Countries.COUNTRIES;

/**
 * COUSIN: historic country codes (ISO 3166-3, tables historiccountries and historiccountrysuccessors), a fallback only:
 * the name and the flag of an alpha-3 code that is not in countries (Genesys country of origin, the country of an
 * institute code). countries is never changed; a code there is never looked up here.
 * <p>
 * Flag: the historic flag of the web app (flag, assets/img/flags-historic) when there is one, else the flag (alpha-2) of
 * the single successor in countries (renamed, merged); divided with no flag of its own: none (the web app shows a
 * neutral icon). The former alpha-2 code is never used for a flag (several are used again by other countries).
 */
public class CousinHistoricCountries
{
	private static final Table<?>       HISTORIC   = DSL.table(DSL.name("historiccountries"));
	private static final Field<Integer> H_ID       = DSL.field(DSL.name("historiccountries", "id"), SQLDataType.INTEGER);
	private static final Field<String>  H_CODE3    = DSL.field(DSL.name("historiccountries", "country_code3"), SQLDataType.VARCHAR);
	private static final Field<String>  H_CODE4    = DSL.field(DSL.name("historiccountries", "country_code4"), SQLDataType.VARCHAR);
	private static final Field<String>  H_NAME     = DSL.field(DSL.name("historiccountries", "country_name"), SQLDataType.VARCHAR);
	private static final Field<Integer> H_FROM     = DSL.field(DSL.name("historiccountries", "valid_from"), SQLDataType.INTEGER);
	private static final Field<Integer> H_TO       = DSL.field(DSL.name("historiccountries", "valid_to"), SQLDataType.INTEGER);
	private static final Field<String>  H_CHANGE   = DSL.field(DSL.name("historiccountries", "change_type"), SQLDataType.VARCHAR);
	private static final Field<String>  H_FLAG     = DSL.field(DSL.name("historiccountries", "flag"), SQLDataType.VARCHAR);
	private static final Table<?>       SUCCESSORS = DSL.table(DSL.name("historiccountrysuccessors"));
	private static final Field<Integer> S_COUNTRY  = DSL.field(DSL.name("historiccountrysuccessors", "historiccountry_id"), SQLDataType.INTEGER);
	private static final Field<String>  S_CODE3    = DSL.field(DSL.name("historiccountrysuccessors", "country_code3"), SQLDataType.VARCHAR);
	private static final Field<Integer> S_POSITION = DSL.field(DSL.name("historiccountrysuccessors", "position"), SQLDataType.INTEGER);

	/** A historic code as the web app shows it */
	public static class Country
	{
		public String             code3;
		public String             code4;
		public String             name;
		public String             period;
		public String             changeType;
		// The alpha-2 code of the flag of the successor (flag-icons), else null
		public String             flagCode;
		// The historic flag of the web app (assets/img/flags-historic/<flag>.svg), else null
		public String             flag;
		// [{code3, name}] in the order of ISO 3166-3
		public List<Map<String, String>> successors = new ArrayList<>();
	}

	/**
	 * Every historic code (by alpha-3, upper case), resolved. Empty when the tables aren't there (the migration not run):
	 * no fallback then, nothing else changes.
	 */
	public static Map<String, Country> load(DSLContext context)
	{
		Map<String, Country> result = new HashMap<>();
		try
		{
			// The current countries: alpha-3 -> [alpha-2, name]
			Map<String, String[]> countries = new HashMap<>();
			context.selectFrom(COUNTRIES).forEach(c -> {
				if (c.getCountryCode3() != null)
					countries.put(c.getCountryCode3().toUpperCase(Locale.ROOT), new String[]{c.getCountryCode2(), c.getCountryName()});
			});

			Map<Integer, Country> byId = new HashMap<>();
			context.select(H_ID, H_CODE3, H_CODE4, H_NAME, H_FROM, H_TO, H_CHANGE, H_FLAG).from(HISTORIC).forEach(r -> {
				String code3 = r.get(H_CODE3).toUpperCase(Locale.ROOT);
				// Never in place of a current country
				if (countries.containsKey(code3))
					return;
				Country country = new Country();
				country.code3 = code3;
				country.code4 = r.get(H_CODE4);
				country.name = r.get(H_NAME);
				Integer from = r.get(H_FROM);
				Integer to = r.get(H_TO);
				country.period = from == null && to == null ? null : Objects.toString(from, "") + "–" + Objects.toString(to, "");
				country.changeType = r.get(H_CHANGE);
				country.flag = r.get(H_FLAG);
				byId.put(r.get(H_ID), country);
				result.put(code3, country);
			});

			Map<Integer, List<String>> successors = new HashMap<>();
			context.select(S_COUNTRY, S_CODE3).from(SUCCESSORS).orderBy(S_COUNTRY, S_POSITION)
				   .forEach(r -> successors.computeIfAbsent(r.get(S_COUNTRY), k -> new ArrayList<>()).add(r.get(S_CODE3).toUpperCase(Locale.ROOT)));

			byId.forEach((id, country) -> {
				List<String> codes = successors.getOrDefault(id, List.of());
				for (String code : codes)
				{
					String[] current = countries.get(code);
					Country historic = result.get(code);
					Map<String, String> successor = new LinkedHashMap<>();
					successor.put("code3", code);
					successor.put("name", current != null ? current[1] : historic != null ? historic.name : code);
					country.successors.add(successor);
				}
				// Renamed / merged: the flag of the current country it became
				if (country.flag == null && codes.size() == 1 && countries.containsKey(codes.get(0)))
					country.flagCode = countries.get(codes.get(0))[0];
			});
		}
		catch (Exception e)
		{
			// The tables aren't there: no fallback
			result.clear();
		}
		return result;
	}

	/** The fields of a row for a historic code: {prefix}Code (flag-icons), {prefix}Flag, {prefix}Name, {prefix}Historic */
	public static void put(Map<String, Object> row, String prefix, Country country)
	{
		row.put(prefix + "Code", country.flagCode);
		row.put(prefix + "Flag", country.flag);
		row.put(prefix + "Name", country.name);
		Map<String, Object> historic = new LinkedHashMap<>();
		historic.put("code4", country.code4);
		historic.put("period", country.period);
		historic.put("changeType", country.changeType);
		historic.put("successors", country.successors);
		row.put(prefix + "Historic", historic);
	}
}
