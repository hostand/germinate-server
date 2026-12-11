package jhi.germinate.server.resource.germplasm;

import jakarta.annotation.security.PermitAll;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.ViewMcpd;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.Database;
import jhi.germinate.server.util.*;
import org.jooq.*;

import java.io.IOException;
import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Germinatebase.*;
import static jhi.germinate.server.database.codegen.tables.Mcpd.*;

@Path("germplasm/{germplasmId}/mcpd")
@Secured
@PermitAll
public class GermplasmMcpdResource
{
	@Context
	protected HttpServletResponse resp;

	@GET
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public ViewMcpd getGermplasmMcpd(@PathParam("germplasmId") Integer germplasmId)
		throws IOException, SQLException
	{
		if (germplasmId == null)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return null;
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			List<Field<?>> fields = new ArrayList<>(Arrays.asList(MCPD.fields()));
			fields.add(MCPD.GERMINATEBASE_ID.as("id"));
			// COUSIN: conservation, EURISCO and in-situ descriptors (columns the jOOQ classes don't know)
			fields.add(CousinMcpdColumns.conservation().as("conservation"));
			CousinMcpdColumns.COLUMNS.forEach((code, field) -> fields.add(field.as(code.toLowerCase(Locale.ROOT))));
			CousinMcpdColumns.CODE_LINKS.keySet().forEach(code -> fields.add(CousinMcpdColumns.codes(code).as(code.toLowerCase(Locale.ROOT))));

			return context.select(fields)
						  .from(MCPD)
						  .leftJoin(GERMINATEBASE).on(GERMINATEBASE.ID.eq(MCPD.GERMINATEBASE_ID))
						  .where(MCPD.GERMINATEBASE_ID.eq(germplasmId))
						  .fetchAnyInto(ViewMcpd.class);
		}
	}

	/**
	 * COUSIN: edits the MCPD of the germplasm: { "<MCPD field>": value, ... } (only the fields sent change; null or ""
	 * clears one). GENUS and ACCENUMB can't be edited. The rules of the MCPD import apply, see CousinGermplasmEdit.
	 * 200: the MCPD after the edit; 400: [{ field, status, value, message }] (nothing changed); 404: no such germplasm.
	 */
	@PUT
	@Secured(UserType.DATA_CURATOR)
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Response putGermplasmMcpd(@PathParam("germplasmId") Integer germplasmId, Map<String, Object> request)
		throws IOException, SQLException
	{
		if (germplasmId == null)
			return Response.status(Response.Status.BAD_REQUEST).build();

		try (Connection conn = Database.getConnection())
		{
			CousinGermplasmEdit.updateMcpd(Database.getContext(conn), germplasmId, request);
		}
		catch (CousinGermplasmEdit.NotFoundException e)
		{
			return Response.status(Response.Status.NOT_FOUND).build();
		}
		catch (CousinGermplasmEdit.EditException e)
		{
			return Response.status(Response.Status.BAD_REQUEST).type(MediaType.APPLICATION_JSON).entity(e.getErrors()).build();
		}

		return Response.ok(getGermplasmMcpd(germplasmId)).build();
	}
}
