package jhi.germinate.server.util;

import com.google.gson.*;
import jhi.germinate.resource.Filter;
import org.jooq.DSLContext;

import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.regex.*;
import java.util.stream.Collectors;

import static jhi.germinate.server.database.codegen.tables.Biologicalstatus.BIOLOGICALSTATUS;
import static jhi.germinate.server.database.codegen.tables.Countries.COUNTRIES;
import static jhi.germinate.server.database.codegen.tables.Mcpd.MCPD;

/**
 * COUSIN: the search of accessions in Genesys (the Search page, "Genesys"), read only.
 * <p>
 * Modes (GENUS always): triplet (INSTCODE + GENUS + ACCENUMB), accenumb (GENUS + ACCENUMB), accename (GENUS + ACCENAME,
 * 3 characters or more), instcode (GENUS + INSTCODE: the accessions of the institute).
 * <p>
 * ACCENUMB: the exact number in its ways of being written (no separator, a space or a hyphen between the letters and the
 * number; the number with leading zeros up to 6 digits: our "JI 2" is "JI0002" in Genesys), plus the numbers starting
 * with it (value%, never a part anywhere). ACCENAME: the phrase (numbers, names and aliases of Genesys).
 * <p>
 * Genesys doesn't sort (its sort is ignored): up to MAX_CANDIDATES are fetched, given a score (exact 100, the same once
 * spaces, hyphens, case and leading zeros are ignored 90, starting with it 70; a name: the same 80, containing it 60),
 * sorted (score, then the number in natural order) and paged here; kept a few minutes for the next pages. More than that
 * many in the instcode mode: the pages of Genesys itself, in its order.
 * <p>
 * All found here (no more than MAX_CANDIDATES): the table filter and the order of a column apply to all of them
 * ("controls"); more than that: neither (a part only would mislead), the Search page asks to refine the search.
 * <p>
 * Each row says if the accession is already in Germinate: the same INSTCODE, GENUS and ACCENUMB (written as above), or
 * its DOI as PUID.
 */
public class CousinGenesysSearch
{
	public static final int MAX_CANDIDATES = 10000;
	public static final int MIN_NAME_CHARS = 3;

	private static final String  SELECT        = "uuid,instituteCode,accessionNumber,accessionName,taxonomy.genus,taxonomy.species,taxonomy.subtaxa,sampStat,countryOfOrigin.code3,doi,historic,pdci.score";
	private static final Pattern NUMBER        = Pattern.compile("^(.*?)[\\s\\-._/]*(\\d+)(.*)$");
	private static final long    CACHE_MILLIS  = 10 * 60 * 1000;
	private static final int     CACHE_ENTRIES = 20;

	private static final HttpClient CLIENT = HttpClient.newBuilder()
													  .connectTimeout(Duration.ofSeconds(10))
													  .followRedirects(HttpClient.Redirect.NORMAL)
													  .build();

	/** The candidates of a search, kept for its next pages */
	private static final Map<String, Candidates> CACHE = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true)
	{
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Candidates> eldest)
		{
			return size() > CACHE_ENTRIES;
		}
	});

	public static class Request
	{
		public String  mode;
		public String  instcode;
		public String  genus;
		public String  accenumb;
		public String  accename;
		public Integer page;
		public Integer limit;
		// The table: the column to sort by (ascending 1 / 0), its filter
		public String   orderBy;
		public Integer  ascending;
		public Filter[] filter;
	}

	public static class InvalidException extends Exception
	{
		public InvalidException(String message)
		{
			super(message);
		}
	}

	private static class Candidates
	{
		long             time;
		List<JsonObject> items        = new ArrayList<>();
		long             genesysTotal = 0;
		boolean          truncated    = false;
		// instcode mode with more than MAX_CANDIDATES: paged by Genesys
		boolean          remotePaging = false;
	}

	/**
	 * A page of the search: { count, data: [rows], genesysTotal, truncated, controls }. With controls (every accession
	 * found is here: no more than MAX_CANDIDATES) the table filter and the order of a column apply to all of them; without
	 * (more than that: a part only) they are ignored, the order of the score (or of Genesys) stays.
	 */
	public static Map<String, Object> search(DSLContext context, Request request, String token)
			throws InvalidException, CousinGenesysPassport.GenesysException
	{
		normalize(request);
		int limit = request.limit == null || request.limit < 1 ? 50 : Math.min(request.limit, 500);
		int page = request.page == null || request.page < 1 ? 1 : request.page;

		Candidates candidates = candidates(request, token);
		boolean controls = controls(candidates);
		List<Map<String, Object>> rows;
		long count;

		if (candidates.remotePaging)
		{
			JsonObject result = query(filter(request), page - 1, limit, token);
			rows = rows(context, content(result));
			count = total(result);
		}
		else if (controls)
		{
			List<Map<String, Object>> all = arranged(rows(context, candidates.items), request);
			count = all.size();
			int from = Math.min((page - 1) * limit, all.size());
			rows = all.subList(from, Math.min(from + limit, all.size()));
		}
		else
		{
			count = candidates.items.size();
			int from = Math.min((page - 1) * limit, candidates.items.size());
			rows = rows(context, candidates.items.subList(from, Math.min(from + limit, candidates.items.size())));
		}

		Map<String, Object> result = new LinkedHashMap<>();
		result.put("count", count);
		result.put("data", rows);
		result.put("genesysTotal", candidates.genesysTotal);
		result.put("truncated", candidates.truncated);
		result.put("controls", controls);
		return result;
	}

	/** The UUIDs of all the candidates (the selection of all of them, its filter applied), at most MAX_CANDIDATES */
	public static List<String> ids(DSLContext context, Request request, String token)
			throws InvalidException, CousinGenesysPassport.GenesysException
	{
		normalize(request);
		Candidates candidates = candidates(request, token);
		if (controls(candidates))
			return arranged(rows(context, candidates.items), request).stream().map(row -> (String) row.get("uuid")).filter(Objects::nonNull).collect(Collectors.toList());
		return candidates.items.stream().map(item -> text(item, "uuid")).filter(Objects::nonNull).collect(Collectors.toList());
	}

	/** Every accession found is here (no more than MAX_CANDIDATES): the filter and the order of the columns apply */
	private static boolean controls(Candidates candidates)
	{
		return !candidates.truncated && !candidates.remotePaging;
	}

	// ---- The filter and the order of the table ----

	/** The columns of the table that can be filtered; all but the institute can be sorted */
	private static final Set<String> FILTER_COLUMNS = Set.of("germplasmName", "germplasmDisplayName", "biologicalStatusName", "instituteCode", "genus", "species", "countryName", "pdci");
	private static final Set<String> SORT_COLUMNS   = Set.of("germplasmName", "germplasmDisplayName", "biologicalStatusName", "genus", "species", "countryName", "pdci");
	// Compared as numbers
	private static final Set<String> NUMBER_COLUMNS = Set.of("pdci");

	/** The rows the filter keeps, in the order of the column asked (else of the score, as they are) */
	private static List<Map<String, Object>> arranged(List<Map<String, Object>> rows, Request request)
	{
		List<Map<String, Object>> result = new ArrayList<>(rows);
		List<Filter> filters = request.filter == null ? List.of() : Arrays.stream(request.filter).filter(f -> f != null && FILTER_COLUMNS.contains(f.getColumn())).collect(Collectors.toList());
		if (!filters.isEmpty())
			result.removeIf(row -> !matches(row, filters));

		if (request.orderBy != null && SORT_COLUMNS.contains(request.orderBy))
		{
			String column = request.orderBy;
			boolean descending = request.ascending != null && request.ascending == 0;
			// Empty values last, both ways; the same values keep the order of the score
			result.sort((a, b) -> {
				String va = cell(a, column);
				String vb = cell(b, column);
				if (va == null || vb == null)
					return va == null ? (vb == null ? 0 : 1) : -1;
				int compared = compare(column, va, vb);
				return descending ? -compared : compared;
			});
		}
		return result;
	}

	/** The filters one after the other, joined by the operator of the one before (as the other tables of Germinate) */
	private static boolean matches(Map<String, Object> row, List<Filter> filters)
	{
		boolean overall = matches(row, filters.get(0));
		for (int i = 1; i < filters.size(); i++)
		{
			boolean condition = matches(row, filters.get(i));
			if ("or".equals(filters.get(i - 1).getOperator()))
				overall = overall || condition;
			else
				overall = overall && condition;
		}
		return overall;
	}

	/** One filter, the case ignored (as the database) */
	private static boolean matches(Map<String, Object> row, Filter filter)
	{
		String value = cell(row, filter.getColumn());
		List<String> values = filter.getValues() == null ? new ArrayList<>() : Arrays.stream(filter.getValues()).filter(v -> v != null && !v.isBlank()).map(String::strip).collect(Collectors.toList());
		if (values.isEmpty())
			values.add("");
		String first = values.get(0);
		String second = values.size() > 1 ? values.get(1) : null;
		String comparator = Objects.toString(filter.getComparator(), "equals");

		switch (comparator)
		{
			case "isNull":
				return value == null;
			case "isNotNull":
				return value != null;
			case "inSet":
				List<String> set = values.size() > 1 ? values : Arrays.stream(first.split(",")).map(String::strip).filter(v -> !v.isEmpty()).collect(Collectors.toList());
				return value != null && set.stream().anyMatch(value::equalsIgnoreCase);
		}
		if (value == null)
			return false;
		switch (comparator)
		{
			case "contains":
				return value.toLowerCase(Locale.ROOT).contains(first.toLowerCase(Locale.ROOT));
			case "between":
				return second != null && compare(filter.getColumn(), value, first) >= 0 && compare(filter.getColumn(), value, second) <= 0;
			case "greaterThan":
				return compare(filter.getColumn(), value, first) > 0;
			case "greaterOrEquals":
				return compare(filter.getColumn(), value, first) >= 0;
			case "lessThan":
				return compare(filter.getColumn(), value, first) < 0;
			case "lessOrEquals":
				return compare(filter.getColumn(), value, first) <= 0;
			case "equals":
			default:
				return NUMBER_COLUMNS.contains(filter.getColumn()) ? compare(filter.getColumn(), value, first) == 0 : value.equalsIgnoreCase(first);
		}
	}

	/** Two values of a column: as numbers (PDCI), else in natural order without case (a value that isn't a number: as text) */
	private static int compare(String column, String a, String b)
	{
		if (NUMBER_COLUMNS.contains(column))
		{
			try
			{
				return new java.math.BigDecimal(a.replace(',', '.')).compareTo(new java.math.BigDecimal(b.replace(',', '.')));
			}
			catch (Exception e)
			{
				// As text below
			}
		}
		return natural(a, b);
	}

	/** A number of the answer, rounded to 2 decimals */
	private static Double number(JsonObject object, String key)
	{
		try
		{
			return object != null && object.has(key) && object.get(key).isJsonPrimitive() ? Math.round(object.get(key).getAsDouble() * 100) / 100.0 : null;
		}
		catch (Exception e)
		{
			return null;
		}
	}

	private static String cell(Map<String, Object> row, String column)
	{
		Object value = row.get(column);
		return value == null ? null : trim(value.toString());
	}

	// ---- The candidates ----

	private static void normalize(Request request)
			throws InvalidException
	{
		if (request == null)
			throw new InvalidException("No search.");
		request.mode = request.mode == null ? "triplet" : request.mode.trim().toLowerCase(Locale.ROOT);
		request.instcode = trim(request.instcode);
		request.genus = trim(request.genus);
		request.accenumb = trim(request.accenumb);
		request.accename = trim(request.accename);
		if (request.instcode != null)
			request.instcode = request.instcode.toUpperCase(Locale.ROOT);

		if (request.genus == null)
			throw new InvalidException("GENUS is required.");
		switch (request.mode)
		{
			case "triplet":
				if (request.instcode == null || request.accenumb == null)
					throw new InvalidException("INSTCODE, GENUS and ACCENUMB are required.");
				request.accename = null;
				break;
			case "accenumb":
				if (request.accenumb == null)
					throw new InvalidException("ACCENUMB is required.");
				request.instcode = null;
				request.accename = null;
				break;
			case "accename":
				if (request.accename == null || request.accename.length() < MIN_NAME_CHARS)
					throw new InvalidException("ACCENAME needs " + MIN_NAME_CHARS + " characters or more.");
				request.instcode = null;
				request.accenumb = null;
				break;
			case "instcode":
				if (request.instcode == null)
					throw new InvalidException("INSTCODE is required.");
				request.accenumb = null;
				request.accename = null;
				break;
			default:
				throw new InvalidException("Unknown mode: " + request.mode + ".");
		}
	}

	private static Candidates candidates(Request request, String token)
			throws CousinGenesysPassport.GenesysException
	{
		String key = String.join("|", request.mode, Objects.toString(request.instcode, ""), request.genus.toLowerCase(Locale.ROOT), Objects.toString(request.accenumb, ""), Objects.toString(request.accename, "").toLowerCase(Locale.ROOT), hash(token));
		Candidates cached = CACHE.get(key);
		if (cached != null && System.currentTimeMillis() - cached.time < CACHE_MILLIS)
			return cached;

		Candidates result = new Candidates();
		Map<String, JsonObject> byUuid = new LinkedHashMap<>();

		if (request.accenumb != null)
		{
			// The exact number written in its ways, then those starting with it
			JsonObject exact = filter(request);
			exact.add("accessionNumber", object("eq", array(exactVariants(request.accenumb))));
			JsonObject exactResult = query(exact, 0, MAX_CANDIDATES, token);
			content(exactResult).forEach(item -> byUuid.putIfAbsent(text(item, "uuid"), item));

			JsonObject prefix = filter(request);
			prefix.add("accessionNumber", object("sw", array(prefixVariants(request.accenumb))));
			JsonObject prefixResult = query(prefix, 0, MAX_CANDIDATES, token);
			content(prefixResult).forEach(item -> byUuid.putIfAbsent(text(item, "uuid"), item));

			result.truncated = total(prefixResult) > MAX_CANDIDATES || total(exactResult) > MAX_CANDIDATES;
			// Both can find the same accession: counted once (an estimate when cut)
			result.genesysTotal = result.truncated ? total(exactResult) + total(prefixResult) : byUuid.size();
		}
		else if (request.accename != null)
		{
			JsonObject phrase = filter(request);
			phrase.addProperty("_text", "\"" + request.accename.replace("\"", " ") + "\"");
			JsonObject phraseResult = query(phrase, 0, MAX_CANDIDATES, token);
			content(phraseResult).forEach(item -> byUuid.putIfAbsent(text(item, "uuid"), item));
			result.genesysTotal = total(phraseResult);
			result.truncated = result.genesysTotal > MAX_CANDIDATES;
		}
		else
		{
			JsonObject all = query(filter(request), 0, MAX_CANDIDATES, token);
			content(all).forEach(item -> byUuid.putIfAbsent(text(item, "uuid"), item));
			result.genesysTotal = total(all);
			// Too many to sort here: the pages of Genesys (its order)
			result.remotePaging = result.genesysTotal > MAX_CANDIDATES;
		}

		byUuid.remove(null);
		List<JsonObject> items = new ArrayList<>(byUuid.values());
		items.forEach(item -> item.addProperty("_score", score(request, item)));
		items.sort(Comparator.<JsonObject>comparingInt(item -> -item.get("_score").getAsInt())
							 .thenComparing((a, b) -> natural(text(a, "accessionNumber"), text(b, "accessionNumber"))));
		result.items = items;
		result.time = System.currentTimeMillis();
		CACHE.put(key, result);
		return result;
	}

	/** The filter of the mode without the number or the name: genus, and the institute when given */
	private static JsonObject filter(Request request)
	{
		JsonObject filter = new JsonObject();
		filter.add("taxonomy", object("genus", array(List.of(request.genus))));
		if (request.instcode != null)
			filter.add("institute", object("code", array(List.of(request.instcode))));
		return filter;
	}

	private static int score(Request request, JsonObject item)
	{
		if (request.accenumb != null)
		{
			String number = text(item, "accessionNumber");
			if (number == null)
				return 0;
			if (number.equalsIgnoreCase(request.accenumb))
				return 100;
			String wanted = comparable(request.accenumb);
			String found = comparable(number);
			if (found.equals(wanted))
				return 90;
			if (found.startsWith(wanted))
				return 70;
			return 50;
		}
		if (request.accename != null)
		{
			String name = text(item, "accessionName");
			return name != null && name.equalsIgnoreCase(request.accename) ? 80 : 60;
		}
		return 0;
	}

	/** The exact number in its ways of being written: without its spaces, separators and leading zeros (Genesys ignores the case) */
	static List<String> exactVariants(String value)
	{
		LinkedHashSet<String> result = new LinkedHashSet<>();
		result.add(value);
		String compact = value.replaceAll("\\s+", "");
		result.add(compact);
		addExactVariants(result, value);
		addExactVariants(result, compact);
		return new ArrayList<>(result);
	}

	private static void addExactVariants(Set<String> result, String value)
	{
		Matcher m = NUMBER.matcher(value);
		if (m.matches())
		{
			String prefix = m.group(1).trim();
			String digits = m.group(2);
			String suffix = m.group(3);
			String bare = digits.replaceFirst("^0+(?=\\d)", "");
			List<String> numbers = new ArrayList<>();
			numbers.add(digits);
			for (int length = bare.length(); length <= 6; length++)
				numbers.add("0".repeat(length - bare.length()) + bare);
			for (String separator : prefix.isEmpty() ? List.of("") : List.of("", " ", "-"))
			{
				for (String number : numbers)
					result.add(prefix + separator + number + suffix);
			}
		}
	}

	/** The beginnings (value%): the number without its spaces, and with no separator, a space or a hyphen after the letters */
	static List<String> prefixVariants(String value)
	{
		LinkedHashSet<String> result = new LinkedHashSet<>();
		String compact = value.replaceAll("\\s+", "");
		for (String written : List.of(value, compact))
		{
			result.add(written);
			Matcher m = NUMBER.matcher(written);
			if (m.matches() && !m.group(1).trim().isEmpty())
			{
				String prefix = m.group(1).trim();
				for (String separator : List.of("", " ", "-"))
					result.add(prefix + separator + m.group(2) + m.group(3));
			}
		}
		return new ArrayList<>(result);
	}

	/** Compared without spaces, hyphens, dots, case and leading zeros: "JI 2" and "JI0002" are the same */
	static String comparable(String value)
	{
		if (value == null)
			return "";
		return value.toUpperCase(Locale.ROOT)
					.replaceAll("[\\s\\-._/]+", "")
					.replaceAll("(?<!\\d)0+(?=\\d)", "");
	}

	/** Natural order: JI2 before JI10 */
	private static int natural(String a, String b)
	{
		if (a == null || b == null)
			return a == null ? (b == null ? 0 : 1) : -1;
		Matcher ma = Pattern.compile("\\d+|\\D+").matcher(a.toUpperCase(Locale.ROOT));
		Matcher mb = Pattern.compile("\\d+|\\D+").matcher(b.toUpperCase(Locale.ROOT));
		while (ma.find() && mb.find())
		{
			String pa = ma.group();
			String pb = mb.group();
			int result;
			if (Character.isDigit(pa.charAt(0)) && Character.isDigit(pb.charAt(0)))
			{
				String na = pa.replaceFirst("^0+(?=\\d)", "");
				String nb = pb.replaceFirst("^0+(?=\\d)", "");
				result = na.length() != nb.length() ? Integer.compare(na.length(), nb.length()) : na.compareTo(nb);
			}
			else
			{
				result = pa.compareTo(pb);
			}
			if (result != 0)
				return result;
		}
		return Integer.compare(a.length(), b.length());
	}

	// ---- The rows ----

	private static List<Map<String, Object>> rows(DSLContext context, List<JsonObject> items)
	{
		Map<Integer, String> statuses = new HashMap<>();
		context.selectFrom(BIOLOGICALSTATUS).forEach(s -> statuses.put(s.getId(), s.getSampstat()));
		Map<String, String[]> countries = new HashMap<>();
		context.selectFrom(COUNTRIES).forEach(c -> {
			if (c.getCountryCode3() != null)
				countries.put(c.getCountryCode3().toUpperCase(Locale.ROOT), new String[]{c.getCountryCode2(), c.getCountryName()});
		});
		// Codes not in countries: ISO 3166-3 (name and flag only)
		Map<String, CousinHistoricCountries.Country> historic = CousinHistoricCountries.load(context);

		// Already in Germinate: the MCPD of the institutes of the rows, and those with a DOI as PUID (one query, whatever
		// the number of rows)
		Set<String> institutes = items.stream().map(i -> text(i, "instituteCode")).filter(Objects::nonNull).map(s -> s.toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
		boolean dois = items.stream().anyMatch(i -> text(i, "doi") != null);
		Map<String, Object[]> byTriplet = new HashMap<>();
		Map<String, Object[]> byPuid = new HashMap<>();
		if (!institutes.isEmpty() || dois)
		{
			context.select(MCPD.GERMINATEBASE_ID, MCPD.INSTCODE, MCPD.GENUS, MCPD.ACCENUMB, MCPD.PUID)
				   .from(MCPD)
				   .where(MCPD.INSTCODE.in(institutes).or(dois ? MCPD.PUID.like("%10.%/%") : org.jooq.impl.DSL.falseCondition()))
				   .forEach(r -> {
					   Object[] found = new Object[]{r.get(MCPD.GERMINATEBASE_ID), r.get(MCPD.ACCENUMB)};
					   if (r.get(MCPD.INSTCODE) != null && r.get(MCPD.GENUS) != null && r.get(MCPD.ACCENUMB) != null)
						   byTriplet.putIfAbsent(tripletKey(r.get(MCPD.INSTCODE), r.get(MCPD.GENUS), r.get(MCPD.ACCENUMB)), found);
					   if (r.get(MCPD.PUID) != null)
						   byPuid.putIfAbsent(r.get(MCPD.PUID).trim(), found);
				   });
		}

		List<Map<String, Object>> result = new ArrayList<>();
		for (JsonObject item : items)
		{
			Map<String, Object> row = new LinkedHashMap<>();
			String uuid = text(item, "uuid");
			String doi = text(item, "doi");
			row.put("uuid", uuid);
			row.put("germplasmName", text(item, "accessionNumber"));
			// No name (or a placeholder of Genesys such as "N/A"): blank
			row.put("germplasmDisplayName", accessionName(text(item, "accessionName")));
			Integer sampStat = integer(item, "sampStat");
			row.put("sampStat", sampStat);
			row.put("biologicalStatusName", sampStat == null ? null : statuses.get(sampStat));
			String instcode = text(item, "instituteCode");
			row.put("instituteCode", instcode);
			// The country of the institute (the first three letters of the FAO code): its flag; a historic code (not in
			// countries): the fallback of ISO 3166-3
			String instituteCode3 = instcode == null || instcode.length() < 3 ? null : instcode.substring(0, 3).toUpperCase(Locale.ROOT);
			String[] instituteCountry = instituteCode3 == null ? null : countries.get(instituteCode3);
			CousinHistoricCountries.Country instituteHistoric = instituteCountry == null && instituteCode3 != null ? historic.get(instituteCode3) : null;
			if (instituteHistoric != null)
			{
				CousinHistoricCountries.put(row, "instituteCountry", instituteHistoric);
			}
			else
			{
				row.put("instituteCountryCode", instituteCountry == null ? null : instituteCountry[0]);
				row.put("instituteCountryName", instituteCountry == null ? null : instituteCountry[1]);
			}
			row.put("genus", text(item, "taxonomy.genus"));
			row.put("species", text(item, "taxonomy.species"));
			row.put("subtaxa", text(item, "taxonomy.subtaxa"));
			String code3 = text(item, "countryOfOrigin.code3");
			String[] country = code3 == null ? null : countries.get(code3.toUpperCase(Locale.ROOT));
			CousinHistoricCountries.Country countryHistoric = country == null && code3 != null ? historic.get(code3.toUpperCase(Locale.ROOT)) : null;
			row.put("countryCode3", code3);
			if (countryHistoric != null)
			{
				CousinHistoricCountries.put(row, "country", countryHistoric);
			}
			else
			{
				row.put("countryCode", country == null ? null : country[0]);
				row.put("countryName", country == null ? code3 : country[1]);
			}
			row.put("doi", doi);
			row.put("historic", bool(item, "historic"));
			// PDCI of Genesys (0-10)
			row.put("pdci", number(item, "pdci.score"));
			row.put("score", item.has("_score") ? item.get("_score").getAsInt() : null);

			Object[] found = null;
			if (text(item, "instituteCode") != null && text(item, "taxonomy.genus") != null && text(item, "accessionNumber") != null)
				found = byTriplet.get(tripletKey(text(item, "instituteCode"), text(item, "taxonomy.genus"), text(item, "accessionNumber")));
			if (found == null && doi != null)
			{
				for (String puid : List.of(doi, CousinGenesysPassport.DOI_URL + doi, "http://dx.doi.org/" + doi, "https://dx.doi.org/" + doi))
				{
					found = byPuid.get(puid);
					if (found != null)
						break;
				}
			}
			row.put("germinateId", found == null ? null : found[0]);
			row.put("germinateName", found == null ? null : found[1]);
			result.add(row);
		}
		return result;
	}

	private static String tripletKey(String instcode, String genus, String accenumb)
	{
		return instcode.trim().toUpperCase(Locale.ROOT) + "|" + genus.trim().toUpperCase(Locale.ROOT) + "|" + comparable(accenumb);
	}

	// ---- Genesys ----

	private static JsonObject query(JsonObject filter, int page, int limit, String token)
			throws CousinGenesysPassport.GenesysException
	{
		try
		{
			HttpRequest request = HttpRequest.newBuilder(URI.create(CousinGenesys.apiUrl() + "/api/v2/acn/query?p=" + page + "&l=" + limit + "&select=" + SELECT))
											 .timeout(Duration.ofSeconds(60))
											 .header("Authorization", "API-Token " + token)
											 .header("Content-Type", "application/json")
											 .header("Accept", "application/json")
											 .POST(HttpRequest.BodyPublishers.ofString(filter.toString(), StandardCharsets.UTF_8))
											 .build();
			HttpResponse<String> response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			if (response.statusCode() != 200)
				throw new CousinGenesysPassport.GenesysException(response.statusCode());
			JsonElement json = JsonParser.parseString(response.body());
			if (!json.isJsonObject())
				throw new CousinGenesysPassport.GenesysException(502);
			return json.getAsJsonObject();
		}
		catch (InterruptedException e)
		{
			Thread.currentThread().interrupt();
			throw new CousinGenesysPassport.GenesysException(504);
		}
		catch (CousinGenesysPassport.GenesysException e)
		{
			throw e;
		}
		catch (Exception e)
		{
			throw new CousinGenesysPassport.GenesysException(502);
		}
	}

	private static List<JsonObject> content(JsonObject result)
	{
		List<JsonObject> items = new ArrayList<>();
		if (result != null && result.has("content") && result.get("content").isJsonArray())
			result.getAsJsonArray("content").forEach(e -> {
				if (e.isJsonObject())
					items.add(e.getAsJsonObject());
			});
		return items;
	}

	private static long total(JsonObject result)
	{
		return result != null && result.has("totalElements") && result.get("totalElements").isJsonPrimitive() ? result.get("totalElements").getAsLong() : 0;
	}

	// ---- JSON ----

	private static JsonObject object(String key, JsonElement value)
	{
		JsonObject result = new JsonObject();
		result.add(key, value);
		return result;
	}

	private static JsonArray array(List<String> values)
	{
		JsonArray result = new JsonArray();
		values.forEach(result::add);
		return result;
	}

	/** Placeholders Genesys has for a missing accession name (the whole value, any case) */
	private static final java.util.regex.Pattern NO_NAME = java.util.regex.Pattern.compile("^(n/?a|n[.]a[.]?|na|unknown|not known|not informed|not available|unnamed|none|null|-+|[?]+|[.]+)$", java.util.regex.Pattern.CASE_INSENSITIVE);

	/** An accession name of Genesys; null when there is none (empty, or a placeholder such as "N/A") */
	public static String accessionName(String name)
	{
		String value = trim(name);
		return value == null || NO_NAME.matcher(value).matches() ? null : value;
	}

	private static String text(JsonObject object, String key)
	{
		if (object == null || !object.has(key) || !object.get(key).isJsonPrimitive())
			return null;
		return trim(object.get(key).getAsString());
	}

	private static Integer integer(JsonObject object, String key)
	{
		try
		{
			return object != null && object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsInt() : null;
		}
		catch (Exception e)
		{
			return null;
		}
	}

	private static Boolean bool(JsonObject object, String key)
	{
		return object != null && object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsBoolean() : null;
	}

	private static String trim(String value)
	{
		if (value == null)
			return null;
		String result = value.trim();
		return result.isEmpty() ? null : result;
	}

	private static String hash(String token)
	{
		try
		{
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(Objects.toString(token, "").getBytes(StandardCharsets.UTF_8));
			return Base64.getEncoder().encodeToString(digest);
		}
		catch (Exception e)
		{
			return Integer.toString(Objects.hashCode(token));
		}
	}
}
