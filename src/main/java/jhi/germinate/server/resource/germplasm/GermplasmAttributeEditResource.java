package jhi.germinate.server.resource.germplasm;

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.Database;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;

import java.sql.*;
import java.util.Map;

/**
 * COUSIN: edits the additional attributes of a germplasm (the ADDITIONAL_ATTRIBUTES sheet of the MCPD template):
 * { "<attribute name>": value, ... } (only the attributes sent change; null or "" removes the value). An attribute that
 * doesn't exist is created (text, for germplasm); the value has to fit the data type of an existing one. See
 * CousinGermplasmEdit. 200: true; 400: [{ field, status, value, message }] (nothing changed); 404: no such germplasm.
 */
@Path("germplasm/{germplasmId}/attribute")
@Secured(UserType.DATA_CURATOR)
public class GermplasmAttributeEditResource extends ContextResource
{
	@PathParam("germplasmId")
	private Integer germplasmId;

	@PUT
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Response putGermplasmAttributes(Map<String, Object> request)
		throws SQLException
	{
		if (germplasmId == null)
			return Response.status(Response.Status.BAD_REQUEST).build();

		try (Connection conn = Database.getConnection())
		{
			CousinGermplasmEdit.updateAttributes(Database.getContext(conn), germplasmId, request);
		}
		catch (CousinGermplasmEdit.NotFoundException e)
		{
			return Response.status(Response.Status.NOT_FOUND).build();
		}
		catch (CousinGermplasmEdit.EditException e)
		{
			return Response.status(Response.Status.BAD_REQUEST).type(MediaType.APPLICATION_JSON).entity(e.getErrors()).build();
		}

		return Response.ok(true).build();
	}
}
