package jhi.germinate.server.resource.traits;

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.TraitUnificationRequest;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.*;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;

import java.sql.*;
import java.util.Arrays;

/** COUSIN: several traits merged into one, administrators only (the rules: CousinVariableEdit) */
@Path("trait/unify")
@Secured(UserType.ADMIN)
public class TraitUnifierResource extends ContextResource
{
	@POST
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Response postTraitUnifier(TraitUnificationRequest request)
		throws SQLException
	{
		if (request == null || request.getPreferredTraitId() == null || request.getOtherTraitIds() == null)
			return Response.status(Response.Status.BAD_REQUEST).build();

		try (Connection conn = Database.getConnection())
		{
			return CousinVariableEdit.TRAIT.merge(Database.getContext(conn), (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal(), request.getPreferredTraitId(), Arrays.asList(request.getOtherTraitIds()));
		}
	}
}
