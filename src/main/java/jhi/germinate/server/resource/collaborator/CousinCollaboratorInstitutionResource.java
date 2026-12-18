package jhi.germinate.server.resource.collaborator;

import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.MediaType;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.*;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;
import org.jooq.*;
import org.jooq.impl.DSL;

import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Collaborators.COLLABORATORS;
import static jhi.germinate.server.database.codegen.tables.Countries.COUNTRIES;
import static jhi.germinate.server.database.codegen.tables.Institutions.INSTITUTIONS;

/**
 * COUSIN: the institutions offered for a collaborator. Not every row of institutions: the MCPD import makes one of any
 * donor/collector/breeder text (often a person's name) and keeps the genebanks of INSTCODE. Offered: those already of a
 * collaborator and those with the name or acronym of an institution of the Gatekeeper users of this database (a new one
 * is typed). Not those of the passport data (a code only).
 */
@Path("collaborator/institution")
@Secured(UserType.DATA_CURATOR)
public class CousinCollaboratorInstitutionResource extends ContextResource
{
	@GET
	@Produces(MediaType.APPLICATION_JSON)
	public List<Map<String, Object>> getInstitutions()
			throws SQLException
	{
		Set<String> names = new HashSet<>();
		Set<String> acronyms = new HashSet<>();
		try
		{
			GatekeeperClient.getUsers().forEach(u -> {
				if (!StringUtils.isEmpty(u.getName()))
					names.add(u.getName().trim().toLowerCase(Locale.ROOT));
				if (!StringUtils.isEmpty(u.getAcronym()))
					acronyms.add(u.getAcronym().trim().toLowerCase(Locale.ROOT));
			});
		}
		catch (Exception e)
		{
			e.printStackTrace();
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			Condition offered = DSL.exists(DSL.selectOne().from(COLLABORATORS).where(COLLABORATORS.INSTITUTION_ID.eq(INSTITUTIONS.ID)));
			if (!names.isEmpty())
				offered = offered.or(DSL.lower(DSL.trim(INSTITUTIONS.NAME)).in(names));
			if (!acronyms.isEmpty())
				offered = offered.or(DSL.lower(DSL.trim(INSTITUTIONS.ACRONYM)).in(acronyms));

			List<Map<String, Object>> result = new ArrayList<>();
			context.select(INSTITUTIONS.ID, INSTITUTIONS.NAME, INSTITUTIONS.ACRONYM, INSTITUTIONS.CODE, INSTITUTIONS.ADDRESS,
						   COUNTRIES.ID, COUNTRIES.COUNTRY_NAME, COUNTRIES.COUNTRY_CODE2)
				   .from(INSTITUTIONS)
				   .leftJoin(COUNTRIES).on(COUNTRIES.ID.eq(INSTITUTIONS.COUNTRY_ID))
				   .where(offered)
				   // Never one of the passport data (with a code, or linked to germplasm)
				   .and(DSL.nullif(DSL.trim(INSTITUTIONS.CODE), "").isNull())
				   .and(DSL.notExists(DSL.selectOne().from(DSL.table(DSL.name("germplasminstitutions"))).where(DSL.field(DSL.name("germplasminstitutions", "institution_id")).eq(INSTITUTIONS.ID))))
				   .orderBy(INSTITUTIONS.NAME)
				   .forEach(r -> {
					   // The keys of institution/table: the lists of the front read both
					   Map<String, Object> i = new LinkedHashMap<>();
					   i.put("institutionId", r.get(INSTITUTIONS.ID));
					   i.put("institutionName", r.get(INSTITUTIONS.NAME));
					   i.put("institutionAcronym", r.get(INSTITUTIONS.ACRONYM));
					   i.put("institutionCode", r.get(INSTITUTIONS.CODE));
					   i.put("institutionAddress", r.get(INSTITUTIONS.ADDRESS));
					   i.put("countryId", r.get(COUNTRIES.ID));
					   i.put("countryName", r.get(COUNTRIES.COUNTRY_NAME));
					   i.put("countryCode", r.get(COUNTRIES.COUNTRY_CODE2));
					   result.add(i);
				   });
			return result;
		}
	}
}
