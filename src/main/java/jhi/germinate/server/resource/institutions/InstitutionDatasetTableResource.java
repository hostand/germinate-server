package jhi.germinate.server.resource.institutions;

import jhi.germinate.resource.ViewTableInstitutionDatasetsWithCoordinates;
import jhi.germinate.server.util.CousinInstitutionCoordinates;
import jakarta.annotation.security.PermitAll;
import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.*;
import jhi.gatekeeper.resource.PaginatedResult;
import jhi.germinate.resource.PaginatedRequest;
import jhi.germinate.server.*;
import jhi.germinate.server.database.codegen.tables.pojos.ViewTableInstitutionDatasets;
import jhi.germinate.server.resource.BaseResource;
import jhi.germinate.server.resource.datasets.DatasetTableResource;
import jhi.germinate.server.util.*;
import org.jooq.*;
import org.jooq.Record;

import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.ViewTableInstitutionDatasets.VIEW_TABLE_INSTITUTION_DATASETS;

@Path("institution/dataset/table")
@Secured
@PermitAll
public class InstitutionDatasetTableResource extends BaseResource
{
	@POST
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Response postInstitutionTable(PaginatedRequest request, @QueryParam("publicOnly") Boolean publicOnly)
			throws SQLException
	{
		processRequest(request);
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			SelectSelectStep<Record> select = context.select();

			List<Integer> availableDatasets = AuthorizationFilter.getDatasetIds(req, (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal(), null, false);

			if (previousCount == -1)
				select.hint("SQL_CALC_FOUND_ROWS");

			SelectJoinStep<Record> from = select.from(VIEW_TABLE_INSTITUTION_DATASETS);

			// Filter here!
			where(from, filters, true);

			// COUSIN: with the coordinates of the institutions
			List<ViewTableInstitutionDatasetsWithCoordinates> result = setPaginationAndOrderBy(from)
					.fetch()
					.into(ViewTableInstitutionDatasetsWithCoordinates.class);

			// Read right after the paged query: FOUND_ROWS() belongs to the last query of the connection
			long count = previousCount == -1 ? context.fetchOne("SELECT FOUND_ROWS()").into(Long.class) : previousCount;

			CousinInstitutionCoordinates.fill(context, result);

			// COUSIN: the statistics count the public datasets only
			if (Boolean.TRUE.equals(publicOnly))
				availableDatasets.retainAll(CousinDatasetEmbargo.publicIds(context));

			// COUSIN: the type of each dataset (every type, the view splits four of them only)
			Map<Integer, String> typeOf = new HashMap<>();
			context.fetch("SELECT d.`id`, COALESCE(t.`description`, 'unknown') FROM `datasets` d LEFT JOIN `datasettypes` t ON t.`id` = d.`datasettype_id`")
				   .forEach(r -> typeOf.put(r.get(0, Integer.class), r.get(1, String.class)));

			// COUSIN: external datasets counted too, each in its dataset type (as the internal ones)
			result.forEach(d -> {
				Integer[] all = restrictIds(d.getAllDatasetIds(), availableDatasets);
				Map<String, List<Integer>> byType = new LinkedHashMap<>();
				if (all != null)
					for (Integer id : all)
						byType.computeIfAbsent(typeOf.getOrDefault(id, "unknown"), k -> new ArrayList<>()).add(id);
				d.setDatasetIdsByType(byType);
				d.setAllDatasetIds(restrictIds(d.getAllDatasetIds(), availableDatasets));
				d.setClimateDatasetIds(restrictIds(d.getClimateDatasetIds(), availableDatasets));
				d.setGenotypeDatasetIds(restrictIds(d.getGenotypeDatasetIds(), availableDatasets));
				d.setPedigreeDatasetIds(restrictIds(d.getPedigreeDatasetIds(), availableDatasets));
				d.setTrialsDatasetIds(restrictIds(d.getTrialsDatasetIds(), availableDatasets));
			});

			return Response.ok(new PaginatedResult<>(result, count)).build();
		}
	}

	private Integer[] restrictIds(Integer[] dbIds, List<Integer> restrictTo)
	{
		if (dbIds != null)
		{
			List<Integer> ids = new ArrayList<>(Arrays.asList(dbIds));
			ids.retainAll(restrictTo);
			return ids.toArray(new Integer[0]);
		}
		else
		{
			return null;
		}
	}
}
