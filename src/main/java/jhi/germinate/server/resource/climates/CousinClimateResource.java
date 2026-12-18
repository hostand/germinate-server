package jhi.germinate.server.resource.climates;

import com.google.gson.JsonObject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.*;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;

import java.sql.*;

/** COUSIN: a climate read for its edition, changed and deleted (the rules: CousinVariableEdit) */
@Path("climate/{climateId:\\d+}")
@Secured(UserType.DATA_CURATOR)
@Produces(MediaType.APPLICATION_JSON)
public class CousinClimateResource extends ContextResource
{
	@PathParam("climateId")
	private Integer climateId;

	@GET
	public Response getClimate()
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			return CousinVariableEdit.CLIMATE.get(Database.getContext(conn), (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal(), climateId);
		}
	}

	@PATCH
	@Consumes(MediaType.APPLICATION_JSON)
	public Response patchClimate(JsonObject content)
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			return CousinVariableEdit.CLIMATE.update(Database.getContext(conn), (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal(), climateId, content);
		}
	}

	@DELETE
	public Response deleteClimate()
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			return CousinVariableEdit.CLIMATE.delete(Database.getContext(conn), (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal(), climateId);
		}
	}
}
