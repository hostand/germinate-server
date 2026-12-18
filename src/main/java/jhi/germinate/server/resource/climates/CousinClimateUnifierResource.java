package jhi.germinate.server.resource.climates;

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.ClimateUnificationRequest;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.*;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;

import java.sql.*;
import java.util.Arrays;

/** COUSIN: several climates merged into one, administrators only (the rules: CousinVariableEdit) */
@Path("climate/unify")
@Secured(UserType.ADMIN)
public class CousinClimateUnifierResource extends ContextResource
{
	@POST
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Response postClimateUnifier(ClimateUnificationRequest request)
		throws SQLException
	{
		if (request == null || request.getPreferredClimateId() == null || request.getOtherClimateIds() == null)
			return Response.status(Response.Status.BAD_REQUEST).build();

		try (Connection conn = Database.getConnection())
		{
			return CousinVariableEdit.CLIMATE.merge(Database.getContext(conn), (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal(), request.getPreferredClimateId(), Arrays.asList(request.getOtherClimateIds()));
		}
	}
}
