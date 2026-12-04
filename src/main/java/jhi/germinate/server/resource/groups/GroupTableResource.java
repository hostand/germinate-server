package jhi.germinate.server.resource.groups;

import jakarta.ws.rs.Path;
import jhi.gatekeeper.resource.PaginatedResult;
import jhi.gatekeeper.server.database.tables.pojos.ViewUserDetails;
import jhi.germinate.resource.PaginatedRequest;
import jhi.germinate.resource.ViewTableGroupsEnriched;
import jhi.germinate.server.*;
import jhi.germinate.server.database.codegen.tables.pojos.ViewTableGroups;
import jhi.germinate.server.resource.BaseResource;
import jhi.germinate.server.util.Secured;
import org.jooq.*;

import jakarta.annotation.security.PermitAll;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import org.jooq.Record;
import org.jooq.conf.ParamType;
import org.jooq.impl.DSL;

import java.sql.*;
import java.util.*;
import java.util.logging.Logger;

import static jhi.germinate.server.database.codegen.tables.ViewTableGroups.*;

@Path("group/table")
@Secured
@PermitAll
public class GroupTableResource extends BaseResource
{
	@POST
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public PaginatedResult<List<ViewTableGroupsEnriched>> getJson(PaginatedRequest request)
			throws SQLException
	{
		AuthenticationFilter.UserDetails userDetails = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();

		processRequest(request);
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			// COUSIN: the columns known to the generated classes and whether it is a reference group (group_is_reference,
			// unknown to them: jOOQ only selects the known ones)
			List<SelectFieldOrAsterisk> fields = new ArrayList<>(Arrays.asList(VIEW_TABLE_GROUPS.fields()));
			fields.add(DSL.field(DSL.name(VIEW_TABLE_GROUPS.getName(), "group_is_reference"), Boolean.class).as("group_is_reference"));
			SelectSelectStep<Record> select = context.select(fields);

			if (previousCount == -1)
				select.hint("SQL_CALC_FOUND_ROWS");

			SelectJoinStep<Record> from = select.from(VIEW_TABLE_GROUPS);

			from.where(VIEW_TABLE_GROUPS.GROUP_VISIBILITY.eq(true)
														 .or(VIEW_TABLE_GROUPS.USER_ID.eq(userDetails.getId())));

			// Filter here!
			where(from, filters, true);

			List<ViewTableGroupsEnriched> result = new ArrayList<>();
			for (Record r : setPaginationAndOrderBy(from).fetch())
			{
				ViewTableGroupsEnriched g = r.into(ViewTableGroupsEnriched.class);
				g.setGroupIsReference(Boolean.TRUE.equals(r.get("group_is_reference", Boolean.class)));
				result.add(g);
			}


			result.forEach(g -> {
				ViewUserDetails user = GatekeeperClient.getUser(g.getUserId());

				if (user != null)
					g.setUserName(user.getFullName());
			});

			long count = previousCount == -1 ? context.fetchOne("SELECT FOUND_ROWS()").into(Long.class) : previousCount;

			return new PaginatedResult<>(result, count);
		}
	}
}
