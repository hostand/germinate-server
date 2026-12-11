package jhi.germinate.server.resource.usergroups;

import jakarta.ws.rs.Path;
import jhi.gatekeeper.server.database.tables.pojos.ViewUserDetails;
import jhi.germinate.resource.UserGroupModificationRequest;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.*;
import jhi.germinate.server.database.codegen.tables.pojos.Usergroups;
import jhi.germinate.server.database.codegen.tables.records.*;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;
import org.jooq.*;
import org.jooq.impl.DSL;

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import java.io.IOException;
import java.sql.*;
import java.util.*;
import java.util.stream.Collectors;

import static jhi.germinate.server.database.codegen.tables.Datasetpermissions.DATASETPERMISSIONS;
import static jhi.germinate.server.database.codegen.tables.Usergroupmembers.*;
import static jhi.germinate.server.database.codegen.tables.Usergroups.*;

@Path("usergroup")
@Secured({UserType.ADMIN})
public class UsergroupResource extends ContextResource
{
	/** COUSIN: whether another group (not the one with this id, if any) has this name: case and surrounding spaces ignored */
	private static boolean nameTaken(DSLContext context, String name, Integer exceptId)
	{
		Condition condition = DSL.lower(DSL.trim(USERGROUPS.NAME)).eq(name.trim().toLowerCase());
		if (exceptId != null)
			condition = condition.and(USERGROUPS.ID.ne(exceptId));
		return context.fetchExists(USERGROUPS, condition);
	}

	@PUT
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Integer putUsergroup(Usergroups group)
		throws IOException, SQLException
	{
		if (StringUtils.isEmpty(group.getName()) || group.getId() != null)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return null;
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			// COUSIN: no two groups with the same name (case and surrounding spaces ignored), Registered Users included
			group.setName(group.getName().trim());
			if (CousinRegisteredUsers.isPresetName(group.getName()) || nameTaken(context, group.getName(), null))
			{
				resp.sendError(Response.Status.CONFLICT.getStatusCode());
				return null;
			}

			group.setCreatedOn(new Timestamp(System.currentTimeMillis()));
			group.setUpdatedOn(new Timestamp(System.currentTimeMillis()));

			UsergroupsRecord record = context.newRecord(USERGROUPS, group);
			record.store();
			return record.getId();
		}
	}

	@PATCH
	@Path("/{usergroupId:\\d+}")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public boolean patchJson(Usergroups group, @PathParam("usergroupId") Integer usergroupId)
		throws IOException, SQLException
	{
		if (group == null || usergroupId == null)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode(), "Missing id or payload");
			return false;
		}
		if (!Objects.equals(group.getId(), usergroupId))
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode(), "Id mismatch");
			return false;
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			UsergroupsRecord dbGroup = context.selectFrom(USERGROUPS)
											  .where(USERGROUPS.ID.eq(usergroupId))
											  .fetchAnyInto(UsergroupsRecord.class);

			if (dbGroup == null)
			{
				resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
				return false;
			}

			// COUSIN: the preset group Registered Users keeps its name, no other group takes it
			boolean preset = (dbGroup.getId() == CousinRegisteredUsers.ID);
			if (!StringUtils.isEmpty(group.getName()) && !Objects.equals(group.getName(), dbGroup.getName()) && (preset || CousinRegisteredUsers.isPresetName(group.getName())))
			{
				resp.sendError(preset ? Response.Status.FORBIDDEN.getStatusCode() : Response.Status.CONFLICT.getStatusCode());
				return false;
			}

			// COUSIN: no two groups with the same name
			if (!StringUtils.isEmpty(group.getName()))
			{
				group.setName(group.getName().trim());
				if (nameTaken(context, group.getName(), usergroupId))
				{
					resp.sendError(Response.Status.CONFLICT.getStatusCode());
					return false;
				}
			}

			// Only update the name if it's not empty
			if (!StringUtils.isEmpty(group.getName()))
				dbGroup.setName(group.getName());
			// Update the description
			dbGroup.setDescription(group.getDescription());
			return dbGroup.store(USERGROUPS.NAME, USERGROUPS.DESCRIPTION) == 1;
		}
	}

	/**
	 * COUSIN: what a user group is used for (asked before deleting it): its number of members and of dataset permissions
	 */
	@GET
	@Path("/{usergroupId:\\d+}/usage")
	@Produces(MediaType.APPLICATION_JSON)
	public Map<String, Integer> getUsergroupUsage(@PathParam("usergroupId") Integer usergroupId)
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			Map<String, Integer> result = new HashMap<>();
			// COUSIN: the members of the preset group Registered Users are not stored: every user account
			result.put("users", CousinRegisteredUsers.isPreset(context, usergroupId) ? CousinRegisteredUsers.getMembers().size() : context.fetchCount(USERGROUPMEMBERS, USERGROUPMEMBERS.USERGROUP_ID.eq(usergroupId)));
			result.put("datasets", context.fetchCount(DATASETPERMISSIONS, DATASETPERMISSIONS.GROUP_ID.eq(usergroupId)));
			// COUSIN: and of data resource permissions
			result.put("fileresources", context.fetchCount(jhi.germinate.server.util.CousinFileresources.PERMISSIONS, jhi.germinate.server.util.CousinFileresources.PERMISSIONS_GROUP_ID.eq(usergroupId)));
			return result;
		}
	}

	@DELETE
	@Path("/{usergroupId:\\d+}")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public boolean deleteUsergroup(@PathParam("usergroupId") Integer usergroupId)
		throws IOException, SQLException
	{
		if (usergroupId == null)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return false;
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			UsergroupsRecord dbGroup = context.selectFrom(USERGROUPS)
											  .where(USERGROUPS.ID.eq(usergroupId))
											  .fetchAnyInto(UsergroupsRecord.class);

			// If it's null, then the id doesn't exist or the user doesn't have access
			if (dbGroup == null)
			{
				resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
				return false;
			}
			// COUSIN: the preset group Registered Users is not deleted
			else if ((dbGroup.getId() == CousinRegisteredUsers.ID))
			{
				resp.sendError(Response.Status.FORBIDDEN.getStatusCode());
				return false;
			}
			else
			{
				int res = dbGroup.delete();

				AuthorizationFilter.refreshUserDatasetInfo(true);

				return res == 1;
			}
		}
	}

	@PATCH
	@Path("/{usergroupId}/user")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public boolean patchUser(@PathParam("usergroupId") Integer usergroupId, UserGroupModificationRequest request)
		throws IOException, SQLException
	{
		if (request == null || usergroupId == null || usergroupId != request.getUserGroupId() || request.getAddOperation() == null)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return false;
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			// COUSIN: the members of the preset group Registered Users are every user account, not given by hand
			if (CousinRegisteredUsers.isPreset(context, usergroupId))
			{
				resp.sendError(Response.Status.FORBIDDEN.getStatusCode());
				return false;
			}

			int res;
			if (request.getAddOperation())
			{
				List<Integer> existingIds = context.selectDistinct(USERGROUPMEMBERS.USER_ID).from(USERGROUPMEMBERS).where(USERGROUPMEMBERS.USERGROUP_ID.eq(request.getUserGroupId())).fetchInto(Integer.class);
				List<Integer> toAdd = new ArrayList<>(Arrays.asList(request.getUserIds()));

				toAdd.removeAll(existingIds);

				InsertValuesStep2<UsergroupmembersRecord, Integer, Integer> step = context.insertInto(USERGROUPMEMBERS, USERGROUPMEMBERS.USER_ID, USERGROUPMEMBERS.USERGROUP_ID);

				toAdd.forEach(id -> step.values(id, request.getUserGroupId()));

				res = step.execute();
			}
			else
			{
				res = context.deleteFrom(USERGROUPMEMBERS)
							  .where(USERGROUPMEMBERS.USERGROUP_ID.eq(request.getUserGroupId()))
							  .and(USERGROUPMEMBERS.USER_ID.in(request.getUserIds()))
							  .execute();
			}

			AuthorizationFilter.refreshUserDatasetInfo(true);

			return res > 0;
		}
	}

	@GET
	@Path("/{usergroupId}/user")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public List<ViewUserDetails> getUserForGroupId(@PathParam("usergroupId") Integer usergroupId)
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			// COUSIN: the preset group Registered Users: every user with access to this Germinate (Gatekeeper)
			if (CousinRegisteredUsers.isPreset(context, usergroupId))
				return new ArrayList<>(CousinRegisteredUsers.getMembers());

			List<ViewUserDetails> result = context.select(
				USERGROUPMEMBERS.USER_ID.as("id"),
				DSL.val("", String.class).as("username"),
				DSL.val("", String.class).as("full_name"),
				DSL.val("", String.class).as("email_address"),
				DSL.val("", String.class).as("name")
			)
												  .from(USERGROUPMEMBERS)
												  .where(USERGROUPMEMBERS.USERGROUP_ID.eq(usergroupId))
												  .fetchInto(ViewUserDetails.class);

			return result.stream()
						 .map(r -> GatekeeperClient.getUser(r.getId()))
						 .filter(Objects::nonNull)
						 .collect(Collectors.toList());
		}
	}
}
