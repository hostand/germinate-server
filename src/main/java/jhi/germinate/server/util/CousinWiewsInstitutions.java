package jhi.germinate.server.util;

import com.google.gson.*;
import jhi.germinate.server.Database;
import jhi.germinate.server.database.codegen.tables.records.InstitutionsRecord;
import org.jooq.DSLContext;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.Duration;
import java.util.*;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import static jhi.germinate.server.database.codegen.tables.Countries.*;
import static jhi.germinate.server.database.codegen.tables.DataImportJobs.*;
import static jhi.germinate.server.database.codegen.tables.Institutions.*;

/**
 * COUSIN: the institutions completed from FAO WIEWS by their institute code (INSTCODE: 3-letter ISO country code and 3
 * digits, e.g. DEU146) whenever one comes in: linked to a germplasm on its passport page, or created/changed by an
 * import. The values WIEWS has replace those of the database (name, acronym, address, phone, email, country); the
 * others stay (contact). Without a valid code, or when WIEWS doesn't know the code or can't be reached, nothing changes.
 */
public class CousinWiewsInstitutions
{
	private static final String  SEARCH_URL   = "https://wiews.fao.org/wiewsOrganizationsSearch";
	private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Z]{3}[0-9]{3}$");
	// The largest values of the columns
	private static final int     MAX_TEXT     = 255;
	private static final int     MAX_ACRONYM  = 20;

	private static final HttpClient CLIENT = HttpClient.newBuilder()
													  .connectTimeout(Duration.ofSeconds(10))
													  .followRedirects(HttpClient.Redirect.NORMAL)
													  .build();

	/** A code WIEWS can know (upper case, trimmed), or null */
	public static String normalizeCode(String code)
	{
		if (code == null)
			return null;
		String result = code.trim().toUpperCase(Locale.ROOT);
		return CODE_PATTERN.matcher(result).matches() ? result : null;
	}

	// The answers of WIEWS for a while (an import of many accessions asks for the same codes again and again): code ->
	// [time, organisation or null for an unknown code]; no answer is not kept
	private static final long                              CACHE_MILLIS = 60 * 60 * 1000;
	private static final java.util.concurrent.ConcurrentHashMap<String, Object[]> CACHE = new java.util.concurrent.ConcurrentHashMap<>();

	/** The organisation of WIEWS with this code, or null (invalid code, unknown code, no answer) */
	public static JsonObject lookUp(String code)
	{
		String valid = normalizeCode(code);
		if (valid == null)
			return null;

		Object[] cached = CACHE.get(valid);
		if (cached != null && System.currentTimeMillis() - (Long) cached[0] < CACHE_MILLIS)
			return cached[1] == null ? null : ((JsonObject) cached[1]).deepCopy();

		Boolean[] answered = {false};
		JsonObject result = ask(valid, answered);
		if (answered[0])
		{
			if (CACHE.size() > 5000)
				CACHE.clear();
			CACHE.put(valid, new Object[]{System.currentTimeMillis(), result == null ? null : result.deepCopy()});
		}
		return result;
	}

	/** The question to WIEWS; answered[0]: WIEWS answered (the code known or not) */
	private static JsonObject ask(String valid, Boolean[] answered)
	{

		JsonObject filters = new JsonObject();
		filters.addProperty("instcode", valid);
		JsonObject body = new JsonObject();
		body.addProperty("lang", "en");
		body.addProperty("size", 1);
		body.addProperty("from", 0);
		body.add("filters", filters);

		try
		{
			HttpRequest request = HttpRequest.newBuilder(URI.create(SEARCH_URL))
											 .timeout(Duration.ofSeconds(20))
											 .header("Content-Type", "text/plain; charset=utf-8")
											 .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
											 .build();
			HttpResponse<String> response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			if (response.statusCode() != 200)
				return null;

			JsonElement json = JsonParser.parseString(response.body());
			if (!json.isJsonObject() || !json.getAsJsonObject().has("data") || !json.getAsJsonObject().get("data").isJsonArray())
				return null;
			answered[0] = true;

			for (JsonElement element : json.getAsJsonObject().getAsJsonArray("data"))
			{
				if (element.isJsonObject() && valid.equalsIgnoreCase(text(element.getAsJsonObject(), "instcode")))
					return element.getAsJsonObject();
			}
		}
		catch (InterruptedException e)
		{
			Thread.currentThread().interrupt();
		}
		catch (Exception e)
		{
			Logger.getLogger("").info("FAO WIEWS lookup of " + valid + " failed: " + e.getMessage());
		}

		return null;
	}

	/**
	 * The institution completed from WIEWS and stored. True when WIEWS knew its code (even if nothing changed).
	 */
	public static boolean fill(DSLContext context, InstitutionsRecord institution)
	{
		if (institution == null)
			return false;

		String code = normalizeCode(institution.getCode());
		JsonObject organisation = lookUp(code);
		if (organisation == null)
			return false;

		String name = text(organisation, "name");
		if (name != null)
			institution.setName(StringUtils.truncate(name, MAX_TEXT));

		String acronym = text(organisation, "acronym");
		if (acronym != null && acronym.length() <= MAX_ACRONYM)
			institution.setAcronym(acronym);

		// "Corrensstrasse 3, 06466 Gatersleben" (the country is its own column)
		String place = join(" ", text(organisation, "zip_code"), text(organisation, "city"));
		String address = join(", ", text(organisation, "address"), place);
		if (address != null)
			institution.setAddress(address);

		String phone = text(organisation, "telephone");
		if (phone != null)
			institution.setPhone(StringUtils.truncate(phone, MAX_TEXT));

		String email = text(organisation, "email");
		if (email != null)
			institution.setEmail(StringUtils.truncate(email, MAX_TEXT));

		// The country of the code (its first three letters, ISO 3166-1 alpha-3)
		Integer countryId = context.select(COUNTRIES.ID).from(COUNTRIES)
								   .where(COUNTRIES.COUNTRY_CODE3.eq(code.substring(0, 3)))
								   .fetchAny(COUNTRIES.ID);
		if (countryId != null)
			institution.setCountryId(countryId);

		if (institution.changed())
			institution.store();

		// The coordinates (columns of COUSIN, unknown to the generated classes: see CousinInstitutionCoordinates)
		BigDecimal latitude = coordinate(text(organisation, "latitude"), 90);
		BigDecimal longitude = coordinate(text(organisation, "longitude"), 180);
		if (latitude != null && longitude != null && institution.getId() != null)
		{
			context.update(INSTITUTIONS)
				   .set(CousinInstitutionCoordinates.LATITUDE, latitude)
				   .set(CousinInstitutionCoordinates.LONGITUDE, longitude)
				   .where(INSTITUTIONS.ID.eq(institution.getId()))
				   .execute();
		}

		return true;
	}

	// A coordinate in decimal degrees within +/- limit, or null
	private static BigDecimal coordinate(String value, double limit)
	{
		if (value == null)
			return null;
		try
		{
			BigDecimal result = new BigDecimal(value.trim());
			return Math.abs(result.doubleValue()) <= limit ? result : null;
		}
		catch (NumberFormatException e)
		{
			return null;
		}
	}

	/**
	 * After an import: the institutions it created or changed (since the job was created) that have a code, completed
	 * from WIEWS in the background (the import job is not held up by WIEWS).
	 */
	public static void fillAfterImport(Integer importJobId)
	{
		if (importJobId == null)
			return;

		Thread thread = new Thread(() -> {
			try (Connection conn = Database.getConnection())
			{
				DSLContext context = Database.getContext(conn);
				Timestamp since = context.select(DATA_IMPORT_JOBS.CREATED_ON).from(DATA_IMPORT_JOBS)
										 .where(DATA_IMPORT_JOBS.ID.eq(importJobId))
										 .fetchAny(DATA_IMPORT_JOBS.CREATED_ON);
				if (since == null)
					return;

				List<InstitutionsRecord> institutions = context.selectFrom(INSTITUTIONS)
															   .where(INSTITUTIONS.CODE.isNotNull())
															   .and(INSTITUTIONS.CREATED_ON.ge(since).or(INSTITUTIONS.UPDATED_ON.ge(since)))
															   .fetch();
				for (InstitutionsRecord institution : institutions)
				{
					if (normalizeCode(institution.getCode()) != null)
						fill(context, institution);
				}
			}
			catch (Exception e)
			{
				e.printStackTrace();
			}
		}, "cousin-wiews-institutions-" + importJobId);
		thread.setDaemon(true);
		thread.start();
	}

	/**
	 * At each start of the server, in the background: the institutions with a valid code but without coordinates or
	 * without a name (empty or "N/A") completed from WIEWS, so that the map of the institutions has them whenever WIEWS
	 * knows them (the older institutions, those of an import while WIEWS could not be reached...). One request per
	 * code, one after the other.
	 */
	public static void fillMissingInBackground()
	{
		Thread thread = new Thread(() -> {
			int filled = 0;
			try (Connection conn = Database.getConnection())
			{
				DSLContext context = Database.getContext(conn);
				List<InstitutionsRecord> institutions = context.selectFrom(INSTITUTIONS)
															   .where(INSTITUTIONS.CODE.isNotNull())
															   .and(CousinInstitutionCoordinates.LATITUDE.isNull()
																										 .or(CousinInstitutionCoordinates.LONGITUDE.isNull())
																										 .or(INSTITUTIONS.NAME.isNull())
																										 .or(INSTITUTIONS.NAME.trim().in("", "N/A", "n/a")))
															   .fetch();
				for (InstitutionsRecord institution : institutions)
				{
					if (normalizeCode(institution.getCode()) != null && fill(context, institution))
						filled++;
				}
				Logger.getLogger("").info("FAO WIEWS: " + filled + " of " + institutions.size() + " institutions without coordinates or name completed");
			}
			catch (Exception e)
			{
				e.printStackTrace();
			}
		}, "cousin-wiews-institutions-start");
		thread.setDaemon(true);
		thread.start();
	}

	// A text value of the JSON, null when missing or empty
	private static String text(JsonObject object, String field)
	{
		JsonElement element = object.get(field);
		if (element == null || element.isJsonNull() || !element.isJsonPrimitive())
			return null;
		String value = element.getAsString().trim();
		return value.isEmpty() ? null : value;
	}

	// The parts that are there, separated
	private static String join(String separator, String... parts)
	{
		StringJoiner joiner = new StringJoiner(separator);
		for (String part : parts)
		{
			if (part != null && !part.isEmpty())
				joiner.add(part);
		}
		return joiner.length() == 0 ? null : joiner.toString();
	}
}
