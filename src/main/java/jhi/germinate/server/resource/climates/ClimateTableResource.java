package jhi.germinate.server.resource.climates;

import jakarta.ws.rs.Path;
import jhi.gatekeeper.resource.PaginatedResult;
import jhi.germinate.resource.PaginatedRequest;
import jhi.germinate.resource.ViewTableClimatesWithRestrictions;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.*;
import jhi.germinate.server.resource.BaseResource;
import jhi.germinate.server.util.*;
import org.jooq.*;
import org.jooq.impl.DSL;

import jakarta.annotation.security.PermitAll;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import org.jooq.Record;

import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.ViewTableClimates.*;

@Path("climate/table")
@Secured
@PermitAll
public class ClimateTableResource extends BaseResource
{
	@POST
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public PaginatedResult<List<ViewTableClimatesWithRestrictions>> postClimateTable(PaginatedRequest request)
		throws SQLException
	{
		processRequest(request);
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			// COUSIN: the columns of the view known to the generated classes and the constraints of the climate (a column they
			// do not know: jOOQ only selects the known ones)
			List<SelectFieldOrAsterisk> fields = new ArrayList<>(Arrays.asList(VIEW_TABLE_CLIMATES.fields()));
			fields.add(DSL.field(DSL.name(VIEW_TABLE_CLIMATES.getName(), "climate_restrictions")).as("climate_restrictions"));
			SelectSelectStep<Record> select = context.select(fields);

			if (previousCount == -1)
				select.hint("SQL_CALC_FOUND_ROWS");

			SelectJoinStep<Record> from = select.from(VIEW_TABLE_CLIMATES);

			// Filter here!
			where(from, filters);

			// COUSIN: with the constraints of each climate (climate_restrictions, unknown to the generated classes)
			List<ViewTableClimatesWithRestrictions> result = ViewTableClimatesWithRestrictions.of(setPaginationAndOrderBy(from).fetch());

			long count = previousCount == -1 ? context.fetchOne("SELECT FOUND_ROWS()").into(Long.class) : previousCount;

			// COUSIN: what a data curator or an administrator can do with each one
			AuthenticationFilter.UserDetails user = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();
			if (user != null && user.isAtLeast(UserType.DATA_CURATOR))
				result.forEach(climate -> climate.setAccess(CousinVariableEdit.CLIMATE.access(context, user, climate.getClimateId())));

			return new PaginatedResult<>(result, count);
		}
	}

	/** COUSIN: the ids of all the climates of the table (its "select all"), as those of the traits */
	@POST
	@Path("/ids")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public PaginatedResult<List<Integer>> postClimateTableIds(PaginatedRequest request)
		throws SQLException
	{
		processRequest(request);
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			SelectJoinStep<Record1<Integer>> from = context.selectDistinct(VIEW_TABLE_CLIMATES.CLIMATE_ID).from(VIEW_TABLE_CLIMATES);

			where(from, filters);

			List<Integer> result = from.fetchInto(Integer.class);
			return new PaginatedResult<>(result, result.size());
		}
	}
}
