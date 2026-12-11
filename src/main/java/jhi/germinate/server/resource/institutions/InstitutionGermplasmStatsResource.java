package jhi.germinate.server.resource.institutions;

import jakarta.annotation.security.PermitAll;
import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.MediaType;
import jhi.germinate.server.Database;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;
import org.jooq.*;

import java.math.BigDecimal;
import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Countries.*;
import static jhi.germinate.server.database.codegen.tables.Germplasminstitutions.*;
import static jhi.germinate.server.database.codegen.tables.Institutions.*;
import static jhi.germinate.server.database.codegen.tables.Mcpd.*;

/**
 * COUSIN: the germplasm of each institution by the role the institution has for them (Data statistics > Germplasm >
 * Institutions): the MCPD links (maintenance, collection, breeding, donor, duplicate) and the liaison institution of
 * in-situ populations (MCPD LIAISONCODE, one or more codes separated by ";" or ","). The institutions of the
 * same code are one (the database may hold a code twice); a liaison code without an institution is given with its code
 * only. With the coordinates of the institution (see CousinInstitutionCoordinates) for the map.
 * [{ code, name, acronym, countryCode2, countryName, latitude, longitude, counts: { type: germplasm }, total }]
 */
@Path("institution/germplasm/stats")
@Secured
@PermitAll
public class InstitutionGermplasmStatsResource extends ContextResource
{
	private static final String LIAISON = "liaison";

	@GET
	@Produces(MediaType.APPLICATION_JSON)
	public List<Map<String, Object>> getInstitutionGermplasmStats()
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			Map<String, Map<String, Object>> byKey = new LinkedHashMap<>();
			Map<Integer, String> keyOfId = new HashMap<>();
			Map<String, String> keyOfCode = new HashMap<>();

			// The institutions (their details), one entry per code
			context.select(INSTITUTIONS.ID, INSTITUTIONS.CODE, INSTITUTIONS.NAME, INSTITUTIONS.ACRONYM, COUNTRIES.COUNTRY_CODE2, COUNTRIES.COUNTRY_NAME,
						   CousinInstitutionCoordinates.LATITUDE, CousinInstitutionCoordinates.LONGITUDE)
				   .from(INSTITUTIONS)
				   .leftJoin(COUNTRIES).on(COUNTRIES.ID.eq(INSTITUTIONS.COUNTRY_ID))
				   .orderBy(INSTITUTIONS.ID)
				   .forEach(r -> {
					   String code = StringUtils.isEmpty(r.get(INSTITUTIONS.CODE)) ? null : r.get(INSTITUTIONS.CODE).trim().toUpperCase(Locale.ROOT);
					   String key = code != null ? "code:" + code : "id:" + r.get(INSTITUTIONS.ID);
					   Map<String, Object> entry = byKey.computeIfAbsent(key, k -> newEntry(code));
					   fillIfEmpty(entry, "name", r.get(INSTITUTIONS.NAME));
					   fillIfEmpty(entry, "acronym", r.get(INSTITUTIONS.ACRONYM));
					   fillIfEmpty(entry, "countryCode2", r.get(COUNTRIES.COUNTRY_CODE2));
					   fillIfEmpty(entry, "countryName", r.get(COUNTRIES.COUNTRY_NAME));
					   BigDecimal latitude = r.get(CousinInstitutionCoordinates.LATITUDE);
					   BigDecimal longitude = r.get(CousinInstitutionCoordinates.LONGITUDE);
					   if (entry.get("latitude") == null && latitude != null && longitude != null)
					   {
						   entry.put("latitude", latitude.doubleValue());
						   entry.put("longitude", longitude.doubleValue());
					   }
					   keyOfId.put(r.get(INSTITUTIONS.ID), key);
					   if (code != null)
						   keyOfCode.put(code, key);
				   });

			// The MCPD links: the germplasm of each institution and type
			Map<String, Map<String, Set<Integer>>> germplasm = new HashMap<>();
			context.select(GERMPLASMINSTITUTIONS.INSTITUTION_ID, GERMPLASMINSTITUTIONS.TYPE, GERMPLASMINSTITUTIONS.GERMINATEBASE_ID)
				   .from(GERMPLASMINSTITUTIONS)
				   .forEach(r -> {
					   String key = keyOfId.get(r.get(GERMPLASMINSTITUTIONS.INSTITUTION_ID));
					   if (key != null && r.get(GERMPLASMINSTITUTIONS.TYPE) != null)
						   add(germplasm, key, r.get(GERMPLASMINSTITUTIONS.TYPE).getLiteral(), r.get(GERMPLASMINSTITUTIONS.GERMINATEBASE_ID));
				   });

			// The liaison institutions (MCPD LIAISONCODE of the germplasm)
			context.select(MCPD.GERMINATEBASE_ID, CousinMcpdColumns.LIAISONCODE)
				   .from(MCPD)
				   .where(CousinMcpdColumns.LIAISONCODE.isNotNull())
				   .forEach(r -> {
					   String value = r.get(CousinMcpdColumns.LIAISONCODE);
					   if (StringUtils.isEmpty(value))
						   return;
					   for (String part : value.split("[;,]"))
					   {
						   String code = part.trim().toUpperCase(Locale.ROOT);
						   if (code.isEmpty())
							   continue;
						   String key = keyOfCode.computeIfAbsent(code, c -> {
							   String k = "code:" + c;
							   byKey.computeIfAbsent(k, kk -> newEntry(c));
							   return k;
						   });
						   add(germplasm, key, LIAISON, r.get(MCPD.GERMINATEBASE_ID));
					   }
				   });

			// The institutions with germplasm, their counts and total (germplasm counted once per type)
			List<Map<String, Object>> result = new ArrayList<>();
			germplasm.forEach((key, types) -> {
				Map<String, Object> entry = byKey.get(key);
				if (entry == null)
					return;
				Map<String, Integer> counts = new LinkedHashMap<>();
				int total = 0;
				for (Map.Entry<String, Set<Integer>> type : types.entrySet())
				{
					counts.put(type.getKey(), type.getValue().size());
					total += type.getValue().size();
				}
				entry.put("counts", counts);
				entry.put("total", total);
				result.add(entry);
			});
			result.sort((a, b) -> Integer.compare((Integer) b.get("total"), (Integer) a.get("total")));
			return result;
		}
	}

	private static Map<String, Object> newEntry(String code)
	{
		Map<String, Object> entry = new LinkedHashMap<>();
		entry.put("code", code);
		entry.put("name", null);
		entry.put("acronym", null);
		entry.put("countryCode2", null);
		entry.put("countryName", null);
		entry.put("latitude", null);
		entry.put("longitude", null);
		return entry;
	}

	private static void fillIfEmpty(Map<String, Object> entry, String field, String value)
	{
		Object current = entry.get(field);
		boolean empty = current == null || current.toString().trim().isEmpty() || "N/A".equalsIgnoreCase(current.toString().trim());
		if (empty && !StringUtils.isEmpty(value) && !"N/A".equalsIgnoreCase(value.trim()))
			entry.put(field, value.trim());
	}

	private static void add(Map<String, Map<String, Set<Integer>>> germplasm, String key, String type, Integer germplasmId)
	{
		if (germplasmId == null)
			return;
		germplasm.computeIfAbsent(key, k -> new LinkedHashMap<>())
				 .computeIfAbsent(type, t -> new HashSet<>())
				 .add(germplasmId);
	}
}
