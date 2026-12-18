package jhi.germinate.server.resource.climates;

import com.google.gson.JsonObject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.*;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;

import java.sql.*;

/** COUSIN: a climate created without an import (the rules: CousinVariableEdit) */
@Path("climate")
@Secured(UserType.DATA_CURATOR)
public class CousinClimateCreationResource extends ContextResource
{
	@POST
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Response postClimate(JsonObject content)
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			return CousinVariableEdit.CLIMATE.create(Database.getContext(conn), (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal(), content);
		}
	}
}
