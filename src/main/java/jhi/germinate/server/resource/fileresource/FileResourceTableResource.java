package jhi.germinate.server.resource.fileresource;

import jakarta.annotation.security.PermitAll;
import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.MediaType;
import jhi.gatekeeper.resource.PaginatedResult;
import jhi.germinate.resource.PaginatedRequest;
import jhi.germinate.server.*;
import jhi.germinate.server.database.codegen.tables.pojos.ViewTableFileresources;
import jhi.germinate.server.resource.BaseResource;
import jhi.germinate.server.util.*;
import org.jooq.*;
import org.jooq.Record;
import org.jooq.impl.DSL;

import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Datasetfileresources.DATASETFILERESOURCES;
import static jhi.germinate.server.database.codegen.tables.ViewTableFileresources.VIEW_TABLE_FILERESOURCES;

@Path("fileresource/table")
@Secured
@PermitAll
public class FileResourceTableResource extends BaseResource
{
	@POST
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public PaginatedResult<List<CousinFileresources.Fileresource>> getJson(PaginatedRequest request)
			throws SQLException
	{
		AuthenticationFilter.UserDetails userDetails = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();
		List<Integer> datasetIds = AuthorizationFilter.getDatasetIds(req, userDetails, null, true);

		processRequest(request);
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			// COUSIN: the columns of the view, with the state and the creator of the resource
			SelectSelectStep<Record> select = context.select(VIEW_TABLE_FILERESOURCES.fields()).select(CousinFileresources.VIEW_STATE, CousinFileresources.VIEW_CREATED_BY);

			if (previousCount == -1)
				select.hint("SQL_CALC_FOUND_ROWS");

			SelectConditionStep<Record> from = select.from(VIEW_TABLE_FILERESOURCES)
													 // Check whether this resource either isn't linked to any dataset
													 .where(VIEW_TABLE_FILERESOURCES.DATASET_IDS.isNull()
																								// Or whether the user has access to the dataset
																								.or(DSL.exists(DSL.selectOne()
																												  .from(DATASETFILERESOURCES)
																												  .where(DATASETFILERESOURCES.FILERESOURCE_ID.eq(VIEW_TABLE_FILERESOURCES.FILERESOURCE_ID)
																																							 .and(DATASETFILERESOURCES.DATASET_ID.in(datasetIds))))))
													 // COUSIN: and its state (public, private, hidden) lets the user see it
													 .and(CousinFileresources.visible(VIEW_TABLE_FILERESOURCES.FILERESOURCE_ID, userDetails));

			// Filter here!
			where(from, filters);

			List<CousinFileresources.Fileresource> result = setPaginationAndOrderBy(from)
					.fetch()
					.into(CousinFileresources.Fileresource.class);

			result.forEach(r -> {
				if (!CollectionUtils.isEmpty(r.getDatasetIds()))
				{
					// Remove all dataset ids they don't have access to
					List<Integer> ids = new ArrayList<>(Arrays.asList(r.getDatasetIds()));
					ids.retainAll(datasetIds);
					r.setDatasetIds(ids.toArray(new Integer[0]));
				}
			});

			long count = previousCount == -1 ? context.fetchOne("SELECT FOUND_ROWS()").into(Long.class) : previousCount;

			return new PaginatedResult<>(result, count);
		}
	}
}
