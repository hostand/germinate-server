package jhi.germinate.server.resource.germplasm;

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.Database;
import jhi.germinate.server.database.codegen.enums.GermplasminstitutionsType;
import jhi.germinate.server.database.codegen.tables.records.InstitutionsRecord;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;
import lombok.*;
import lombok.experimental.Accessors;
import org.jooq.DSLContext;

import java.io.IOException;
import java.sql.*;
import java.util.List;

import static jhi.germinate.server.database.codegen.tables.Germinatebase.*;
import static jhi.germinate.server.database.codegen.tables.Germplasminstitutions.*;
import static jhi.germinate.server.database.codegen.tables.Institutions.*;
import static jhi.germinate.server.database.codegen.tables.Mcpd.*;

/**
 * COUSIN: the institution of a germplasm for one MCPD institution type (maintenance, collection, breeding, donor,
 * duplicate), by its institute code (mandatory), from the passport page. The institution with that code is used (or
 * created) and completed from FAO WIEWS (see CousinWiewsInstitutions; nothing taken when WIEWS doesn't know the code).
 * With previousInstitutionId the link to that institution (of the same type) is replaced, otherwise the link is added.
 * DELETE removes the link of one type. The institution itself is never deleted (other germplasm may use it).
 * The maintenance institution (INSTCODE) identifies the germplasm with GENUS and ACCENUMB: it can be added to a germplasm
 * without one or replaced by another one, never removed (409). Its code is also the MCPD INSTCODE, and the default PUID
 * (made of the three, see CousinPuid) follows it.
 */
@Path("germplasm/{germplasmId}/institution")
@Secured(UserType.DATA_CURATOR)
public class GermplasmInstitutionResource extends ContextResource
{
	@PathParam("germplasmId")
	private Integer germplasmId;

	@PUT
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Integer putGermplasmInstitution(GermplasmInstitutionRequest request)
		throws SQLException, IOException
	{
		String code = request == null ? null : CousinWiewsInstitutions.normalizeCode(request.getCode());
		GermplasminstitutionsType type = request == null || request.getType() == null ? null : GermplasminstitutionsType.lookupLiteral(request.getType());

		if (germplasmId == null || code == null || type == null)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return null;
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			if (!context.fetchExists(GERMINATEBASE, GERMINATEBASE.ID.eq(germplasmId)))
			{
				resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
				return null;
			}

			// A germplasm with a maintenance institution: only replaced, no second one added
			if (type == GermplasminstitutionsType.maintenance && !canSetMaintenance(context, request.getPreviousInstitutionId()))
			{
				resp.sendError(Response.Status.CONFLICT.getStatusCode(), "The germplasm already has a maintenance institution (INSTCODE).");
				return null;
			}

			// The institution of this code (the oldest when there are several), or a new one
			InstitutionsRecord institution = context.selectFrom(INSTITUTIONS)
													.where(INSTITUTIONS.CODE.eq(code))
													.orderBy(INSTITUTIONS.ID)
													.limit(1)
													.fetchAny();
			if (institution == null)
			{
				institution = context.newRecord(INSTITUTIONS);
				institution.setCode(code);
				institution.setName("");
				institution.store();
			}

			// Its data from FAO WIEWS (nothing changes when WIEWS doesn't know the code or can't be reached)
			CousinWiewsInstitutions.fill(context, institution);

			Integer institutionId = institution.getId();
			Integer previousId = request.getPreviousInstitutionId();

			context.transaction(configuration -> {
				DSLContext tx = configuration.dsl();

				if (previousId != null && !previousId.equals(institutionId))
				{
					tx.deleteFrom(GERMPLASMINSTITUTIONS)
					  .where(GERMPLASMINSTITUTIONS.GERMINATEBASE_ID.eq(germplasmId))
					  .and(GERMPLASMINSTITUTIONS.INSTITUTION_ID.eq(previousId))
					  .and(GERMPLASMINSTITUTIONS.TYPE.eq(type))
					  .execute();
				}

				tx.insertInto(GERMPLASMINSTITUTIONS, GERMPLASMINSTITUTIONS.GERMINATEBASE_ID, GERMPLASMINSTITUTIONS.INSTITUTION_ID, GERMPLASMINSTITUTIONS.TYPE)
				  .values(germplasmId, institutionId, type)
				  .onDuplicateKeyIgnore()
				  .execute();

				// The new maintenance institution is the INSTCODE of the germplasm; the default PUID is made again with it
				if (type == GermplasminstitutionsType.maintenance)
				{
					CousinPuid.clearDefault(tx, germplasmId);
					tx.update(MCPD).set(MCPD.INSTCODE, code).where(MCPD.GERMINATEBASE_ID.eq(germplasmId)).execute();
				}
				// A germplasm without PUID: INSTCODE:GENUS:ACCENUMB
				CousinPuid.fill(tx, germplasmId);
			});

			// When it was edited
			CousinLastUpdate.touch(context, germplasmId);

			return institutionId;
		}
	}

	/**
	 * Removes the link of the germplasm to this institution for this type (the institution itself stays: other germplasm
	 * or collaborators may use it)
	 */
	@DELETE
	@Produces(MediaType.APPLICATION_JSON)
	public boolean deleteGermplasmInstitution(@QueryParam("institutionId") Integer institutionId, @QueryParam("type") String typeName)
		throws SQLException, IOException
	{
		GermplasminstitutionsType type = typeName == null ? null : GermplasminstitutionsType.lookupLiteral(typeName);

		if (germplasmId == null || institutionId == null || type == null)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return false;
		}
		if (type == GermplasminstitutionsType.maintenance)
		{
			resp.sendError(Response.Status.CONFLICT.getStatusCode(), "The maintenance institution (INSTCODE) of a germplasm can't be removed.");
			return false;
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			boolean removed = context.deleteFrom(GERMPLASMINSTITUTIONS)
									 .where(GERMPLASMINSTITUTIONS.GERMINATEBASE_ID.eq(germplasmId))
									 .and(GERMPLASMINSTITUTIONS.INSTITUTION_ID.eq(institutionId))
									 .and(GERMPLASMINSTITUTIONS.TYPE.eq(type))
									 .execute() > 0;
			// When it was edited
			if (removed)
				CousinLastUpdate.touch(context, germplasmId);
			return removed;
		}
	}

	/** Whether the germplasm has no maintenance institution yet, or the one to replace is one of them */
	private boolean canSetMaintenance(DSLContext context, Integer previousInstitutionId)
	{
		List<Integer> current = context.select(GERMPLASMINSTITUTIONS.INSTITUTION_ID)
									   .from(GERMPLASMINSTITUTIONS)
									   .where(GERMPLASMINSTITUTIONS.GERMINATEBASE_ID.eq(germplasmId))
									   .and(GERMPLASMINSTITUTIONS.TYPE.eq(GermplasminstitutionsType.maintenance))
									   .fetchInto(Integer.class);
		return current.isEmpty() || (previousInstitutionId != null && current.contains(previousInstitutionId));
	}

	@Getter
	@Setter
	@NoArgsConstructor
	@Accessors(chain = true)
	public static class GermplasmInstitutionRequest
	{
		// maintenance, collection, breeding, donor or duplicate
		private String  type;
		// The institute code (3-letter ISO country code and 3 digits)
		private String  code;
		// The institution whose link of this type is replaced (null: the link is added)
		private Integer previousInstitutionId;
	}
}
