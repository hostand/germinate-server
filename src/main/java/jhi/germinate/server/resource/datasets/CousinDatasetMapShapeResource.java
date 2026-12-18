package jhi.germinate.server.resource.datasets;

import jakarta.annotation.security.PermitAll;
import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.*;
import jhi.germinate.server.database.codegen.tables.records.FileresourcesRecord;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;
import org.jooq.DSLContext;

import java.io.IOException;
import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Datasets.DATASETS;

/**
 * COUSIN: the map shapes (shapefile of the plots, CousinShapefile) of a dataset: listed for who can see its data,
 * deleted by the users who can add to it (as its map overlays). The zip itself: fileresource/{id}.
 */
@Path("dataset/{datasetId}/mapshape")
@Secured
@PermitAll
public class CousinDatasetMapShapeResource extends ContextResource
{
	@PathParam("datasetId")
	private Integer datasetId;

	private boolean canEdit(DSLContext context)
	{
		AuthenticationFilter.UserDetails user = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();
		return user != null && user.isAtLeast(UserType.DATA_CURATOR)
			&& context.fetchExists(DATASETS, DATASETS.ID.eq(datasetId).and(CousinDatasetUpload.editableBy(user.getId(), user.isAtLeast(UserType.ADMIN))));
	}

	/** { editable, shapes: [{ id, name, plots, size, date }] } */
	@GET
	@Produces(MediaType.APPLICATION_JSON)
	public Map<String, Object> getShapes()
		throws SQLException, IOException
	{
		if (!AuthorizationFilter.getDatasetIds(req, (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal(), null, true).contains(datasetId))
		{
			resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
			return null;
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			List<Map<String, Object>> shapes = new ArrayList<>();
			for (FileresourcesRecord s : CousinShapefile.of(context, datasetId))
			{
				Map<String, Object> shape = new LinkedHashMap<>();
				shape.put("id", s.getId());
				shape.put("name", s.getName());
				shape.put("plots", CousinShapefile.plots(s));
				shape.put("size", s.getFilesize());
				shape.put("date", s.getCreatedOn() == null ? null : s.getCreatedOn().toLocalDateTime().toLocalDate().toString());
				shapes.add(shape);
			}
			return Map.of("editable", canEdit(context), "shapes", shapes);
		}
	}

	@DELETE
	@Path("/{shapeId:\\d+}")
	@Produces(MediaType.APPLICATION_JSON)
	public Boolean deleteShape(@PathParam("shapeId") Integer shapeId)
		throws SQLException, IOException
	{
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			if (!canEdit(context))
			{
				resp.sendError(Response.Status.FORBIDDEN.getStatusCode());
				return null;
			}
			if (!CousinShapefile.delete(context, datasetId, shapeId))
			{
				resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
				return null;
			}
			return true;
		}
	}
}
