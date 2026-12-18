package jhi.germinate.server.util;

import com.google.gson.*;
import jhi.germinate.server.database.codegen.tables.records.McpdRecord;
import jhi.germinate.server.util.CousinGermplasmEdit.EditError;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import java.math.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.stream.Collectors;

import static jhi.germinate.server.database.codegen.tables.Attributedata.ATTRIBUTEDATA;
import static jhi.germinate.server.database.codegen.tables.Attributes.ATTRIBUTES;
import static jhi.germinate.server.database.codegen.tables.Mcpd.MCPD;

/**
 * COUSIN: the passport of a germplasm in Genesys, found by its triplet (INSTCODE + GENUS + ACCENUMB), read only.
 * <p>
 * The answer: the columns of the MCPD template and the additional attributes (Genesys identifiers, PDCI, last update),
 * only values that pass the rules of the MCPD import (the checks of CousinGermplasmEdit, which follow the import, run
 * without writing: checkMcpd / checkAttributes; the others are listed as rejected). Read only: the source of a future
 * import of MCPD from Genesys straight into the database.
 * <ul>
 * <li>coordinates only as decimals (DECLATITUDE, DECLONGITUDE), never the DMS ones (Germinate keeps one kind)</li>
 * <li>PUID the DOI as a link (https://doi.org/...), when Genesys has one</li>
 * <li>lists joined with ";", yes/no as 1/0, ACCEURL with its spaces encoded</li>
 * <li>DUPLSITE plus the Svalbard Global Seed Vault (NOR051) when Genesys says a duplicate is there</li>
 * <li>the names of the institutions with a code (DONOR, COLL, BRED, DUPL) from FAO WIEWS, else the name Genesys has</li>
 * <li>OTHERNUMB without the numbers that are the ACCENAME or the DONORNUMB (synonyms made once)</li>
 * <li>the Genesys token: the one of the settings, or the one of the caller (CousinGenesysResource decides)</li>
 * </ul>
 */
public class CousinGenesysPassport
{
	public static final String SVALBARD_CODE = "NOR051";
	public static final String DOI_URL       = "https://doi.org/";

	private static final HttpClient CLIENT = HttpClient.newBuilder()
													  .connectTimeout(Duration.ofSeconds(10))
													  .followRedirects(HttpClient.Redirect.NORMAL)
													  .build();

	public static class NotFoundException extends Exception
	{
	}

	public static class GenesysException extends Exception
	{
		public final int status;

		public GenesysException(int status)
		{
			super("Genesys answered " + status);
			this.status = status;
		}
	}

	/**
	 * The passport of the germplasm in Genesys. NotFoundException: no germplasm (or no MCPD) with this id.
	 */
	public static Map<String, Object> lookUp(DSLContext context, Integer germplasmId, String genesysToken)
			throws NotFoundException, GenesysException
	{
		String authorization = "API-Token " + genesysToken;
		McpdRecord mcpd = context.selectFrom(MCPD).where(MCPD.GERMINATEBASE_ID.eq(germplasmId)).fetchAny();
		if (mcpd == null)
			throw new NotFoundException();

		Map<String, Object> result = new LinkedHashMap<>();
		result.put("germplasmId", germplasmId);
		Map<String, String> triplet = new LinkedHashMap<>();
		triplet.put("INSTCODE", trim(mcpd.getInstcode()));
		triplet.put("GENUS", trim(mcpd.getGenus()));
		triplet.put("ACCENUMB", trim(mcpd.getAccenumb()));
		result.put("triplet", triplet);

		if (triplet.containsValue(null))
		{
			result.put("matches", 0);
			result.put("reason", "incompleteTriplet");
			return result;
		}

		// The triplet, without case. The accession number also in its other ways of being written, as the search does: our
		// "CGN 10193" is "CGN10193" in Genesys
		String accenumb = triplet.get("ACCENUMB");
		JsonObject filter = new JsonObject();
		filter.add("institute", object("code", array(triplet.get("INSTCODE"))));
		filter.add("taxonomy", object("genus", array(triplet.get("GENUS"))));
		filter.add("accessionNumber", object("eq", array(CousinGenesysSearch.exactVariants(accenumb).toArray(new String[0]))));
		JsonObject page = post("/api/v2/acn/query?p=0&l=50&select=uuid,instituteCode,accessionNumber,taxonomy.genus,historic", filter, authorization);

		List<JsonObject> found = new ArrayList<>();
		if (page.has("content") && page.get("content").isJsonArray())
		{
			for (JsonElement element : page.getAsJsonArray("content"))
			{
				JsonObject item = element.getAsJsonObject();
				if (triplet.get("INSTCODE").equalsIgnoreCase(text(item, "instituteCode"))
						&& CousinGenesysSearch.comparable(accenumb).equals(CousinGenesysSearch.comparable(text(item, "accessionNumber")))
						&& triplet.get("GENUS").equalsIgnoreCase(text(item, "taxonomy.genus")))
					found.add(item);
			}
		}

		result.put("matches", found.size());
		if (found.isEmpty())
			return result;

		// More than one: the number closest to ours first (the same, the same without its spaces, another way of writing it),
		// then the current one before an old (historic) record
		found.sort(Comparator.<JsonObject>comparingInt(item -> distance(accenumb, text(item, "accessionNumber")))
							 .thenComparing(item -> Boolean.TRUE.equals(bool(item, "historic"))));
		JsonObject accession = get("/api/v2/acn/" + text(found.get(0), "uuid"), authorization);

		Map<String, Object> genesys = new LinkedHashMap<>();
		genesys.put("uuid", text(accession, "uuid"));
		genesys.put("url", text(accession, "_publicUrl"));
		genesys.put("doi", text(accession, "doi"));
		genesys.put("historic", bool(accession, "historic"));
		genesys.put("lastModified", text(accession, "lastModifiedDate"));
		result.put("genesys", genesys);

		result.putAll(build(context, germplasmId, accession, null));
		return result;
	}

	/** How far the number of Genesys is from ours (no case): 0 the same, 1 the same without spaces, 2 written otherwise */
	private static int distance(String ours, String genesys)
	{
		if (ours.equalsIgnoreCase(genesys))
			return 0;
		return ours.replaceAll("\\s+", "").equalsIgnoreCase(genesys.replaceAll("\\s+", "")) ? 1 : 2;
	}

	/**
	 * Whether the germplasm was imported from Genesys: it has the GENESYS_UUID attribute and not from an edit with the data
	 * of Genesys (cousin_genesys_updates, see saveAttributes). Those aren't improved from Genesys.
	 */
	public static boolean isImported(DSLContext context, Integer germplasmId)
	{
		return context.fetchExists(ATTRIBUTEDATA.join(ATTRIBUTES).on(ATTRIBUTES.ID.eq(ATTRIBUTEDATA.ATTRIBUTE_ID)),
				ATTRIBUTES.TARGET_TABLE.eq("germinatebase")
							   .and(ATTRIBUTES.NAME.eq("GENESYS_UUID"))
							   .and(ATTRIBUTEDATA.FOREIGN_ID.eq(germplasmId))
							   .and(DSL.nullif(DSL.trim(ATTRIBUTEDATA.VALUE), "").isNotNull()))
				&& !context.fetchExists(DSL.table("cousin_genesys_updates"), DSL.field("germinatebase_id").eq(germplasmId));
	}

	/**
	 * The GENESYS_* attributes of a germplasm edited with the data of Genesys: those of the accession now (one it no
	 * longer has is removed). The accession has to be the one of the triplet of the germplasm, and the germplasm not
	 * imported from Genesys: false (nothing saved) otherwise.
	 */
	public static boolean saveAttributes(DSLContext context, Integer germplasmId, String uuid, String genesysToken)
			throws NotFoundException, GenesysException, CousinGermplasmEdit.EditException, CousinGermplasmEdit.NotFoundException
	{
		McpdRecord mcpd = context.selectFrom(MCPD).where(MCPD.GERMINATEBASE_ID.eq(germplasmId)).fetchAny();
		if (mcpd == null)
			throw new NotFoundException();
		if (isImported(context, germplasmId))
			return false;

		JsonObject accession = fetch(uuid, genesysToken);
		String instcode = trim(mcpd.getInstcode());
		String genus = trim(mcpd.getGenus());
		String accenumb = trim(mcpd.getAccenumb());
		if (instcode == null || genus == null || accenumb == null
				|| !instcode.equalsIgnoreCase(accessionText(accession, "instituteCode"))
				|| !genus.equalsIgnoreCase(accessionText(accession, "genus"))
				|| !CousinGenesysSearch.comparable(accenumb).equals(CousinGenesysSearch.comparable(accessionText(accession, "accessionNumber"))))
			return false;

		@SuppressWarnings("unchecked")
		List<Map<String, Object>> attributes = (List<Map<String, Object>>) build(context, germplasmId, accession, null).get("attributes");
		Map<String, Object> request = new LinkedHashMap<>();
		CousinGermplasmEdit.GENESYS_ATTRIBUTES.forEach(name -> request.put(name, null));
		attributes.forEach(a -> request.put((String) a.get("name"), Map.of("value", a.get("value"), "description", a.get("description"))));

		// First: the germplasm is never left with the attributes but taken as imported
		context.execute("INSERT INTO `cousin_genesys_updates` (`germinatebase_id`) VALUES (?) ON DUPLICATE KEY UPDATE `updated_on` = CURRENT_TIMESTAMP", germplasmId);
		CousinGermplasmEdit.updateGenesysAttributes(context, germplasmId, request);
		return true;
	}

	/** The whole accession of Genesys (GET /api/v2/acn/{uuid}) */
	public static JsonObject fetch(String uuid, String genesysToken)
			throws GenesysException
	{
		return get("/api/v2/acn/" + uuid, "API-Token " + genesysToken);
	}

	/** COUSIN: the details of an accession (with its image gallery: imageGallery.images) */
	public static JsonObject fetchDetails(String uuid, String genesysToken)
			throws GenesysException
	{
		return get("/api/v2/acn/details/" + uuid, "API-Token " + genesysToken);
	}

	/**
	 * The passport of an accession of Genesys for one germplasm: { mcpd, attributes, rejected }, only the values the checks
	 * of the edit take for this germplasm (the others in rejected). extra: MCPD fields checked with them (e.g. INSTCODE of
	 * a germplasm made for the import), kept apart from mcpd.
	 */
	public static Map<String, Object> build(DSLContext context, Integer germplasmId, JsonObject accession, Map<String, Object> extra)
			throws NotFoundException
	{
		Map<String, Object> result = new LinkedHashMap<>();

		// Only what the edit takes: the refused values out (again until none, a field can depend on another)
		List<Map<String, Object>> rejected = new ArrayList<>();
		Map<String, Object> passport = mcpd(accession);
		for (int round = 0; round < 5 && !passport.isEmpty(); round++)
		{
			Map<String, Object> request = new LinkedHashMap<>(passport);
			if (extra != null)
				request.putAll(extra);
			List<EditError> errors = check(() -> CousinGermplasmEdit.checkMcpd(context, germplasmId, request));
			if (!reject(errors, passport, rejected))
				break;
		}
		result.put("mcpd", passport);

		// The date and time of the database (LASTUPDATE is NOW() of the database): its offset from UTC
		Integer offset = context.select(DSL.field("TIMESTAMPDIFF(SECOND, UTC_TIMESTAMP(), NOW())", Integer.class)).fetchOne(0, Integer.class);
		List<Map<String, Object>> attributes = attributes(accession, offset == null ? 0 : offset);
		for (int round = 0; round < 5 && !attributes.isEmpty(); round++)
		{
			Map<String, Object> request = new LinkedHashMap<>();
			attributes.forEach(a -> request.put((String) a.get("name"), Map.of("value", a.get("value"), "description", a.get("description"))));
			List<EditError> errors = check(() -> CousinGermplasmEdit.checkAttributes(context, germplasmId, request));
			Set<String> refused = new HashSet<>();
			for (EditError error : errors)
			{
				if (error.getField() != null)
					refused.add(error.getField().toUpperCase(Locale.ROOT));
				rejected.add(rejection(error));
			}
			if (refused.isEmpty())
			{
				if (!errors.isEmpty())
					attributes.clear();
				break;
			}
			attributes.removeIf(a -> refused.contains(((String) a.get("name")).toUpperCase(Locale.ROOT)));
		}
		result.put("attributes", attributes);
		result.put("rejected", rejected);

		return result;
	}

	/** The values of the import of an accession: its triplet and its names, from the whole accession */
	public static String accessionText(JsonObject accession, String key)
	{
		if ("genus".equals(key))
			return text(obj(accession, "taxonomy"), "genus");
		return text(accession, key);
	}

	/** The MCPD fields (only the ones with a value, in the order of the MCPD template) */
	private static Map<String, Object> mcpd(JsonObject a)
	{
		Map<String, Object> m = new LinkedHashMap<>();
		Map<String, String> wiews = new HashMap<>();
		JsonObject taxonomy = obj(a, "taxonomy");
		JsonObject coll = obj(a, "coll");
		JsonObject geo = obj(a, "geo");

		String doi = text(a, "doi");
		put(m, "PUID", doi == null ? null : DOI_URL + doi);
		put(m, "COLLNUMB", text(coll, "collNumb"));
		List<String> collCodes = strings(coll, "collCode");
		put(m, "COLLCODE", collCodes.isEmpty() ? null : String.join(";", collCodes));
		put(m, "COLLNAME", names(wiews, collCodes, strings(coll, "collName")));
		put(m, "COLLINSTADDRESS", joined(coll, "collInstAddress"));
		put(m, "COLLMISSID", text(coll, "collMissId"));
		put(m, "SPECIES", text(taxonomy, "species"));
		put(m, "SPAUTHOR", text(taxonomy, "spAuthor"));
		put(m, "SUBTAXA", text(taxonomy, "subtaxa"));
		put(m, "SUBTAUTHOR", text(taxonomy, "subtAuthor"));
		put(m, "CROPNAME", text(a, "cropName"));
		put(m, "ACCENAME", text(a, "accessionName"));
		put(m, "ACQDATE", text(a, "acquisitionDate"));
		put(m, "ORIGCTY", text(a, "origCty"));
		put(m, "COLLSITE", text(coll, "collSite"));
		put(m, "DECLATITUDE", decimal(geo, "latitude", 6));
		put(m, "DECLONGITUDE", decimal(geo, "longitude", 6));
		put(m, "COORDUNCERT", integer(geo, "uncertainty"));
		put(m, "COORDDATUM", text(geo, "datum"));
		put(m, "GEOREFMETH", text(geo, "method"));
		put(m, "ELEVATION", decimal(geo, "elevation", 2));
		put(m, "COLLDATE", text(coll, "collDate"));
		List<String> bredCodes = strings(a, "breederCode");
		put(m, "BREDCODE", bredCodes.isEmpty() ? null : String.join(";", bredCodes));
		put(m, "BREDNAME", names(wiews, bredCodes, strings(a, "breederName")));
		put(m, "SAMPSTAT", integer(a, "sampStat"));
		put(m, "ANCEST", text(a, "ancest"));
		put(m, "COLLSRC", integer(coll, "collSrc"));
		put(m, "DONORCODE", text(a, "donorCode"));
		String donorCode = text(a, "donorCode");
		String donorName = donorCode == null ? null : institutionName(wiews, donorCode);
		put(m, "DONORNAME", donorName != null ? donorName : text(a, "donorName"));
		put(m, "DONORNUMB", text(a, "donorNumb"));
		put(m, "OTHERNUMB", otherNumbers(a, text(a, "accessionName"), text(a, "donorNumb")));

		// The duplicates: the safety duplicate in Svalbard is one of them
		List<String> duplicates = new ArrayList<>(strings(a, "duplSite"));
		if (Boolean.TRUE.equals(bool(a, "sgsv")) || Boolean.TRUE.equals(bool(a, "inSvalbard")))
		{
			if (duplicates.stream().noneMatch(SVALBARD_CODE::equalsIgnoreCase))
				duplicates.add(SVALBARD_CODE);
		}
		if (!duplicates.isEmpty())
		{
			put(m, "DUPLSITE", String.join(";", duplicates));
			List<String> names = new ArrayList<>();
			for (String code : duplicates)
				names.add(Objects.toString(institutionName(wiews, code), ""));
			if (names.stream().anyMatch(n -> !n.isEmpty()))
				put(m, "DUPLINSTNAME", String.join(";", names));
		}

		put(m, "STORAGE", joined(a, "storage"));
		Boolean mls = bool(a, "mlsStatus");
		put(m, "MLSSTAT", mls == null ? null : (mls ? 1 : 0));
		put(m, "REMARKS", remarks(a));

		// The EURISCO descriptors of COUSIN
		String url = text(a, "acceUrl");
		put(m, "ACCEURL", url == null ? null : url.replace(" ", "%20"));
		Boolean aegis = bool(a, "aegis");
		put(m, "AEGISSTAT", aegis == null ? null : (aegis ? 1 : 0));
		Boolean historic = bool(a, "historic");
		put(m, "HISTORIC", historic == null ? null : (historic ? 1 : 0));

		return m;
	}

	/** The additional attributes: name (short), description (English), data type, value */
	private static List<Map<String, Object>> attributes(JsonObject a, int offsetSeconds)
	{
		List<Map<String, Object>> result = new ArrayList<>();
		attribute(result, "GENESYS_UUID", "Identifier (UUID) of the accession in Genesys", "text", text(a, "uuid"));
		attribute(result, "GENESYS_URL", "Page of the accession in Genesys", "text", text(a, "_publicUrl"));
		attribute(result, "GENESYS_PDCI", "Passport Data Completeness Index (PDCI) of the accession in Genesys (0-10)", "numeric", decimal(obj(a, "pdci"), "score", 2));
		// Date and time as LASTUPDATE stores it: YYYY-MM-DD HH:MM:SS in the time of the database (Genesys gives UTC);
		// a text attribute, as LASTUPDATE (a date attribute takes only YYYY-MM-DD)
		attribute(result, "GENESYS_UPDATED", "Last update of the accession in Genesys", "text", dateTime(text(a, "lastModifiedDate"), offsetSeconds));

		return result;
	}

	/** An ISO instant of Genesys (2026-05-07T15:49:17Z) as YYYY-MM-DD HH:MM:SS in the time of the database; null if unreadable */
	private static String dateTime(String instant, int offsetSeconds)
	{
		if (instant == null)
			return null;
		try
		{
			return java.time.OffsetDateTime.parse(instant)
										   .withOffsetSameInstant(java.time.ZoneOffset.ofTotalSeconds(offsetSeconds))
										   .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
		}
		catch (Exception e)
		{
			return null;
		}
	}

	private static void attribute(List<Map<String, Object>> list, String name, String description, String dataType, Object value)
	{
		if (value == null)
			return;
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("name", name);
		item.put("description", description);
		item.put("dataType", dataType);
		item.put("value", value);
		list.add(item);
	}

	/** OTHERNUMB as MCPD: INSTCODE:number when Genesys knows who uses it, ";" between them */
	private static String otherNumbers(JsonObject a, String accename, String donorNumb)
	{
		Set<String> known = new HashSet<>();
		if (accename != null)
			Arrays.stream(accename.split(";")).map(String::trim).map(v -> v.toLowerCase(Locale.ROOT)).forEach(known::add);
		if (donorNumb != null)
			known.add(donorNumb.trim().toLowerCase(Locale.ROOT));
		if (!a.has("aliases") || !a.get("aliases").isJsonArray())
			return null;
		LinkedHashSet<String> numbers = new LinkedHashSet<>();
		for (JsonElement element : a.getAsJsonArray("aliases"))
		{
			JsonObject alias = element.getAsJsonObject();
			if (!"OTHERNUMB".equals(text(alias, "aliasType")) || text(alias, "name") == null || known.contains(text(alias, "name").toLowerCase(Locale.ROOT)))
				continue;
			String usedBy = text(alias, "usedBy");
			numbers.add(usedBy == null ? text(alias, "name") : usedBy + ":" + text(alias, "name"));
		}
		return numbers.isEmpty() ? null : String.join(";", numbers);
	}

	/** REMARKS as MCPD: field:remark when Genesys says the field, ";" between them */
	private static String remarks(JsonObject a)
	{
		if (!a.has("remarks") || !a.get("remarks").isJsonArray())
			return null;
		List<String> remarks = new ArrayList<>();
		for (JsonElement element : a.getAsJsonArray("remarks"))
		{
			JsonObject remark = element.getAsJsonObject();
			String text = text(remark, "remark");
			if (text == null)
				continue;
			String field = text(remark, "fieldName");
			remarks.add(field == null ? text : field + ":" + text);
		}
		return remarks.isEmpty() ? null : String.join(";", remarks);
	}

	/** The name of an institution in FAO WIEWS (asked once per code), or null */
	private static String institutionName(Map<String, String> wiews, String code)
	{
		String key = code.trim().toUpperCase(Locale.ROOT);
		if (!wiews.containsKey(key))
		{
			JsonObject organisation = CousinWiewsInstitutions.lookUp(key);
			wiews.put(key, organisation == null ? null : text(organisation, "name"));
		}
		return wiews.get(key);
	}

	/**
	 * One name per code (WIEWS, else the name Genesys has at the same place), then the names Genesys has without a code
	 */
	private static String names(Map<String, String> wiews, List<String> codes, List<String> genesysNames)
	{
		List<String> result = new ArrayList<>();
		for (int i = 0; i < codes.size(); i++)
		{
			String name = institutionName(wiews, codes.get(i));
			if (name == null && i < genesysNames.size())
				name = genesysNames.get(i);
			result.add(Objects.toString(name, ""));
		}
		for (int i = codes.size(); i < genesysNames.size(); i++)
			result.add(genesysNames.get(i));
		return result.stream().allMatch(String::isEmpty) ? null : String.join(";", result);
	}

	// ---- The checks of the edit ----

	private interface Check
	{
		List<EditError> run() throws CousinGermplasmEdit.NotFoundException;
	}

	private static List<EditError> check(Check check)
			throws NotFoundException
	{
		try
		{
			return check.run();
		}
		catch (CousinGermplasmEdit.NotFoundException e)
		{
			throw new NotFoundException();
		}
	}

	/** The refused fields out of the values (all of them on an error of no field); false when nothing was refused */
	private static boolean reject(List<EditError> errors, Map<String, Object> values, List<Map<String, Object>> rejected)
	{
		if (errors.isEmpty())
			return false;
		boolean removed = false;
		for (EditError error : errors)
		{
			rejected.add(rejection(error));
			if (error.getField() != null && values.remove(error.getField().toUpperCase(Locale.ROOT)) != null)
				removed = true;
		}
		if (!removed)
			values.clear();
		return removed;
	}

	private static Map<String, Object> rejection(EditError error)
	{
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("field", error.getField());
		item.put("value", error.getValue());
		item.put("status", error.getStatus());
		item.put("message", error.getMessage());
		return item;
	}

	// ---- Genesys ----

	private static JsonObject post(String path, JsonObject body, String authorization)
			throws GenesysException
	{
		return send(HttpRequest.newBuilder(URI.create(CousinGenesys.apiUrl() + path))
							   .header("Content-Type", "application/json")
							   .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8)), authorization);
	}

	private static JsonObject get(String path, String authorization)
			throws GenesysException
	{
		return send(HttpRequest.newBuilder(URI.create(CousinGenesys.apiUrl() + path)).GET(), authorization);
	}

	private static JsonObject send(HttpRequest.Builder builder, String authorization)
			throws GenesysException
	{
		try
		{
			HttpResponse<String> response = CLIENT.send(builder.timeout(Duration.ofSeconds(30))
															   .header("Authorization", authorization)
															   .header("Accept", "application/json")
															   .build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			if (response.statusCode() != 200)
				throw new GenesysException(response.statusCode());
			JsonElement json = JsonParser.parseString(response.body());
			if (!json.isJsonObject())
				throw new GenesysException(502);
			return json.getAsJsonObject();
		}
		catch (InterruptedException e)
		{
			Thread.currentThread().interrupt();
			throw new GenesysException(504);
		}
		catch (GenesysException e)
		{
			throw e;
		}
		catch (Exception e)
		{
			throw new GenesysException(502);
		}
	}

	// ---- JSON ----

	private static JsonObject object(String key, JsonElement value)
	{
		JsonObject result = new JsonObject();
		result.add(key, value);
		return result;
	}

	private static JsonArray array(String... values)
	{
		JsonArray result = new JsonArray();
		for (String value : values)
			result.add(value);
		return result;
	}

	private static JsonObject obj(JsonObject object, String key)
	{
		if (object == null || !object.has(key) || !object.get(key).isJsonObject())
			return null;
		return object.getAsJsonObject(key);
	}

	/** A text (also "taxonomy.genus" of the flat answers of the query); empty as null */
	private static String text(JsonObject object, String key)
	{
		if (object == null || !object.has(key) || !object.get(key).isJsonPrimitive())
			return null;
		return trim(object.get(key).getAsString());
	}

	private static Boolean bool(JsonObject object, String key)
	{
		if (object == null || !object.has(key) || !object.get(key).isJsonPrimitive())
			return null;
		return object.get(key).getAsBoolean();
	}

	private static Integer integer(JsonObject object, String key)
	{
		if (object == null || !object.has(key) || !object.get(key).isJsonPrimitive())
			return null;
		try
		{
			return object.get(key).getAsBigDecimal().intValueExact();
		}
		catch (Exception e)
		{
			return null;
		}
	}

	/** A number rounded (the floats of Genesys: 13.800000205636024 is 13.8) */
	private static BigDecimal decimal(JsonObject object, String key, int scale)
	{
		if (object == null || !object.has(key) || !object.get(key).isJsonPrimitive())
			return null;
		try
		{
			BigDecimal value = object.get(key).getAsBigDecimal().setScale(scale, RoundingMode.HALF_UP).stripTrailingZeros();
			return value.scale() < 0 ? value.setScale(0) : value;
		}
		catch (Exception e)
		{
			return null;
		}
	}

	private static List<String> strings(JsonObject object, String key)
	{
		if (object == null || !object.has(key) || !object.get(key).isJsonArray())
			return new ArrayList<>();
		List<String> result = new ArrayList<>();
		for (JsonElement element : object.getAsJsonArray(key))
		{
			if (element.isJsonPrimitive() && trim(element.getAsString()) != null)
				result.add(trim(element.getAsString()));
		}
		return result;
	}

	private static String joined(JsonObject object, String key)
	{
		List<String> values = strings(object, key);
		return values.isEmpty() ? null : values.stream().distinct().collect(Collectors.joining(";"));
	}

	private static void put(Map<String, Object> map, String key, Object value)
	{
		if (value != null)
			map.put(key, value);
	}

	private static String trim(String value)
	{
		if (value == null)
			return null;
		String result = value.trim();
		return result.isEmpty() ? null : result;
	}
}
