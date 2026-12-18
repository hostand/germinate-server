package jhi.germinate.server.resource.traits;

import com.google.gson.JsonObject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.*;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;

import java.sql.*;

/** COUSIN: a trait created without an import (the rules: CousinVariableEdit) */
@Path("trait")
@Secured(UserType.DATA_CURATOR)
public class CousinTraitCreationResource extends ContextResource
{
	@POST
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Response postTrait(JsonObject content)
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			return CousinVariableEdit.TRAIT.create(Database.getContext(conn), (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal(), content);
		}
	}
}
