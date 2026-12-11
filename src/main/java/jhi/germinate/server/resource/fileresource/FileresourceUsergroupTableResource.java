package jhi.germinate.server.resource.fileresource;

import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.*;
import jhi.gatekeeper.resource.PaginatedResult;
import jhi.germinate.resource.PaginatedRequest;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.*;
import jhi.germinate.server.database.codegen.tables.pojos.ViewTableUsergroups;
import jhi.germinate.server.resource.BaseResource;
import jhi.germinate.server.util.*;
import org.jooq.*;
import org.jooq.Record;
import org.jooq.impl.DSL;

import java.io.IOException;
import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.ViewTableUsergroups.VIEW_TABLE_USERGROUPS;

/**
 * COUSIN: the user groups given access to a private data resource (as DatasetUsergroupTableResource for the datasets):
 * POST their table, POST /ids their ids, PATCH adds (addOperation true) or removes the groups given (groupIds). See
 * CousinFileresources.
 */
@Path("fileresource/{fileresourceId:\\d+}/usergroup")
@Secured({UserType.ADMIN})
public class FileresourceUsergroupTableResource extends BaseResource
{
	@PathParam("fileresourceId")
	private Integer fileresourceId;

	@PATCH
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public boolean patchFileresourceUsergroups(CousinFileresources.PermissionRequest request)
		throws SQLException, IOException
	{
		if (request == null || this.fileresourceId == null || !Objects.equals(this.fileresourceId, request.getFileresourceId()) || request.getAddOperation() == null || request.getGroupIds() == null)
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
				List<Integer> existingIds = context.selectDistinct(CousinFileresources.PERMISSIONS_GROUP_ID)
												   .from(CousinFileresources.PERMISSIONS)
												   .where(CousinFileresources.PERMISSIONS_FILERESOURCE_ID.eq(fileresourceId))
												   .and(CousinFileresources.PERMISSIONS_GROUP_ID.isNotNull())
												   .fetchInto(Integer.class);
				Set<Integer> toAdd = new LinkedHashSet<>(Arrays.asList(request.getGroupIds()));
				toAdd.remove(null);
				toAdd.removeAll(existingIds);

				for (Integer id : toAdd)
					res += context.insertInto(CousinFileresources.PERMISSIONS, CousinFileresources.PERMISSIONS_FILERESOURCE_ID, CousinFileresources.PERMISSIONS_GROUP_ID)
								  .values(fileresourceId, id)
								  .execute();
			}
			else
			{
				res = context.deleteFrom(CousinFileresources.PERMISSIONS)
							 .where(CousinFileresources.PERMISSIONS_FILERESOURCE_ID.eq(fileresourceId))
							 .and(CousinFileresources.PERMISSIONS_GROUP_ID.in(request.getGroupIds()))
							 .execute();
			}

			return res > 0;
		}
	}

	private Condition hasPermission()
	{
		return DSL.exists(DSL.selectOne()
							 .from(CousinFileresources.PERMISSIONS)
							 .where(CousinFileresources.PERMISSIONS_GROUP_ID.eq(VIEW_TABLE_USERGROUPS.USER_GROUP_ID))
							 .and(CousinFileresources.PERMISSIONS_FILERESOURCE_ID.eq(fileresourceId)));
	}

	@POST
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public PaginatedResult<List<ViewTableUsergroups>> postFileresourceUsergroupTable(PaginatedRequest request)
		throws IOException, SQLException
	{
		if (fileresourceId == null)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return null;
		}

		processRequest(request);
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			SelectSelectStep<Record> select = context.select();

			if (previousCount == -1)
				select.hint("SQL_CALC_FOUND_ROWS");

			SelectJoinStep<Record> from = select.from(VIEW_TABLE_USERGROUPS);
			from.where(hasPermission());

			// Filter here!
			where(from, filters);

			List<ViewTableUsergroups> result = setPaginationAndOrderBy(from)
				.fetch()
				.into(ViewTableUsergroups.class);

			long count = previousCount == -1 ? context.fetchOne("SELECT FOUND_ROWS()").into(Long.class) : previousCount;

			return new PaginatedResult<>(result, count);
		}
	}

	@POST
	@Path("/ids")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public PaginatedResult<List<Integer>> getFileresourceUsergroupIds(PaginatedRequest request)
		throws SQLException
	{
		processRequest(request);
		currentPage = 0;
		pageSize = Integer.MAX_VALUE;
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			SelectJoinStep<Record1<Integer>> from = context.selectDistinct(VIEW_TABLE_USERGROUPS.USER_GROUP_ID)
														   .from(VIEW_TABLE_USERGROUPS);
			from.where(hasPermission());

			// Filter here!
			where(from, filters);

			List<Integer> result = setPaginationAndOrderBy(from)
				.fetch()
				.into(Integer.class);

			return new PaginatedResult<>(result, result.size());
		}
	}
}
