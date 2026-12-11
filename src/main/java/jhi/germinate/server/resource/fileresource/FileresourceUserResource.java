package jhi.germinate.server.resource.fileresource;

import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.*;
import jhi.gatekeeper.server.database.tables.pojos.ViewUserDetails;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.*;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;
import org.jooq.DSLContext;

import java.io.IOException;
import java.sql.*;
import java.util.*;
import java.util.stream.Collectors;

/**
 * COUSIN: the users given access to a private data resource (as DatasetUserResource for the datasets): GET the users,
 * PATCH adds (addOperation true) or removes the users given (userIds). See CousinFileresources.
 */
@Path("fileresource/{fileresourceId:\\d+}/user")
@Secured(UserType.ADMIN)
public class FileresourceUserResource extends ContextResource
{
	@PathParam("fileresourceId")
	private Integer fileresourceId;

	@PATCH
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public boolean patchFileresourceUser(CousinFileresources.PermissionRequest request)
		throws IOException, SQLException
	{
		if (request == null || this.fileresourceId == null || !Objects.equals(this.fileresourceId, request.getFileresourceId()) || request.getAddOperation() == null || request.getUserIds() == null)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return false;
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			int res = 0;
			if (request.getAddOperation())
			{
				List<Integer> existingIds = context.selectDistinct(CousinFileresources.PERMISSIONS_USER_ID)
												   .from(CousinFileresources.PERMISSIONS)
												   .where(CousinFileresources.PERMISSIONS_FILERESOURCE_ID.eq(fileresourceId))
												   .and(CousinFileresources.PERMISSIONS_USER_ID.isNotNull())
												   .fetchInto(Integer.class);
				Set<Integer> toAdd = new LinkedHashSet<>(Arrays.asList(request.getUserIds()));
				toAdd.remove(null);
				toAdd.removeAll(existingIds);

				for (Integer id : toAdd)
					res += context.insertInto(CousinFileresources.PERMISSIONS, CousinFileresources.PERMISSIONS_FILERESOURCE_ID, CousinFileresources.PERMISSIONS_USER_ID)
								  .values(fileresourceId, id)
								  .execute();
			}
			else
			{
				res = context.deleteFrom(CousinFileresources.PERMISSIONS)
							 .where(CousinFileresources.PERMISSIONS_FILERESOURCE_ID.eq(fileresourceId))
							 .and(CousinFileresources.PERMISSIONS_USER_ID.in(request.getUserIds()))
							 .execute();
			}

			return res > 0;
		}
	}

	@GET
	@Produces(MediaType.APPLICATION_JSON)
	public List<ViewUserDetails> getFileresourceUser()
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			List<Integer> ids = context.selectDistinct(CousinFileresources.PERMISSIONS_USER_ID)
									   .from(CousinFileresources.PERMISSIONS)
									   .where(CousinFileresources.PERMISSIONS_FILERESOURCE_ID.eq(fileresourceId))
									   .and(CousinFileresources.PERMISSIONS_USER_ID.isNotNull())
									   .fetchInto(Integer.class);

			return ids.stream()
					  .map(GatekeeperClient::getUser)
					  .filter(Objects::nonNull)
					  .collect(Collectors.toList());
		}
	}
}
