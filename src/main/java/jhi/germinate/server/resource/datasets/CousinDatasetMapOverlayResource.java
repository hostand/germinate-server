package jhi.germinate.server.resource.datasets;

import jakarta.annotation.security.PermitAll;
import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.*;
import jhi.germinate.server.database.codegen.enums.MapoverlaysReferenceTable;
import jhi.germinate.server.database.codegen.routines.DatasetMeta;
import jhi.germinate.server.database.codegen.tables.records.MapoverlaysRecord;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;
import org.jooq.*;
import org.jooq.impl.DSL;

import java.io.IOException;
import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Climates.CLIMATES;
import static jhi.germinate.server.database.codegen.tables.Datasetmeta.DATASETMETA;
import static jhi.germinate.server.database.codegen.tables.Datasets.DATASETS;
import static jhi.germinate.server.database.codegen.tables.Mapoverlays.MAPOVERLAYS;
import static jhi.germinate.server.database.codegen.tables.Phenotypes.PHENOTYPES;

/**
 * COUSIN: the map overlays (GeoTIFFs) of a dataset: listed for who can see its data, deleted by the users who can add
 * to it (CousinDatasetUpload.editableBy: administrators; its creator; the users given a permission on it while private).
 */
@Path("dataset/{datasetId}/mapoverlay")
@Secured
@PermitAll
public class CousinDatasetMapOverlayResource extends ContextResource
{
	@PathParam("datasetId")
	private Integer datasetId;

	private boolean canEdit(DSLContext context)
	{
		AuthenticationFilter.UserDetails user = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();
		return user != null && user.isAtLeast(UserType.DATA_CURATOR)
			&& context.fetchExists(DATASETS, DATASETS.ID.eq(datasetId).and(CousinDatasetUpload.editableBy(user.getId(), user.isAtLeast(UserType.ADMIN))));
	}

	private boolean isVisible()
	{
		return AuthorizationFilter.getDatasetIds(req, (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal(), null, true).contains(datasetId);
	}

	/** { editable, overlays: [{ id, name, variable, date, description }] }, the latest first */
	@GET
	@Produces(MediaType.APPLICATION_JSON)
	public Map<String, Object> getOverlays()
		throws SQLException, IOException
	{
		if (!isVisible())
		{
			resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
			return null;
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			return Map.of("editable", canEdit(context), "overlays", overlays(context, datasetId));
		}
	}

	public static List<Map<String, Object>> overlays(DSLContext context, Integer datasetId)
	{
		List<Map<String, Object>> result = new ArrayList<>();
		context.select(MAPOVERLAYS.ID, MAPOVERLAYS.NAME, MAPOVERLAYS.DESCRIPTION, MAPOVERLAYS.RECORDING_DATE, CLIMATES.NAME, PHENOTYPES.NAME)
			   .from(MAPOVERLAYS)
			   .leftJoin(CLIMATES).on(MAPOVERLAYS.REFERENCE_TABLE.eq(MapoverlaysReferenceTable.climates).and(CLIMATES.ID.eq(MAPOVERLAYS.FOREIGN_ID)))
			   .leftJoin(PHENOTYPES).on(MAPOVERLAYS.REFERENCE_TABLE.eq(MapoverlaysReferenceTable.phenotypes).and(PHENOTYPES.ID.eq(MAPOVERLAYS.FOREIGN_ID)))
			   .where(MAPOVERLAYS.DATASET_ID.eq(datasetId).and(DSL.coalesce(MAPOVERLAYS.IS_LEGEND, false).eq(false)))
			   .orderBy(MAPOVERLAYS.RECORDING_DATE.desc(), MAPOVERLAYS.ID.desc())
			   .forEach(r -> {
				   Map<String, Object> o = new LinkedHashMap<>();
				   o.put("id", r.get(MAPOVERLAYS.ID));
				   o.put("name", r.get(MAPOVERLAYS.NAME));
				   o.put("variable", r.get(CLIMATES.NAME) != null ? r.get(CLIMATES.NAME) : r.get(PHENOTYPES.NAME));
				   o.put("date", r.get(MAPOVERLAYS.RECORDING_DATE) == null ? null : r.get(MAPOVERLAYS.RECORDING_DATE).toLocalDateTime().toLocalDate().toString());
				   o.put("description", r.get(MAPOVERLAYS.DESCRIPTION));
				   result.add(o);
			   });
		return result;
	}

	/** Deleted with its image, the data points counted again: { dataPointCount } */
	@DELETE
	@Path("/{overlayId:\\d+}")
	@Produces(MediaType.APPLICATION_JSON)
	public Map<String, Object> deleteOverlay(@PathParam("overlayId") Integer overlayId)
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
			if (!delete(context, datasetId, overlayId))
			{
				resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
				return null;
			}

			Map<String, Object> result = new HashMap<>();
			result.put("dataPointCount", context.select(DATASETMETA.NR_OF_DATA_POINTS).from(DATASETMETA).where(DATASETMETA.DATASET_ID.eq(datasetId)).fetchAny(DATASETMETA.NR_OF_DATA_POINTS));
			return result;
		}
	}

	/** False: not an overlay of the dataset */
	public static boolean delete(DSLContext context, Integer datasetId, Integer overlayId)
	{
		MapoverlaysRecord overlay = context.selectFrom(MAPOVERLAYS).where(MAPOVERLAYS.ID.eq(overlayId).and(MAPOVERLAYS.DATASET_ID.eq(datasetId))).fetchAny();
		if (overlay == null)
			return false;

		java.io.File image = CousinGeotiff.imageFile(overlay.getId(), overlay.getName());
		overlay.delete();

		// Those of before are named after the overlay: kept while another one has the same name
		if (image.getName().equals(overlayId + ".png") || !context.fetchExists(MAPOVERLAYS, MAPOVERLAYS.NAME.eq(overlay.getName())))
			image.delete();

		// Deleted already: a problem with the counts must not read as a failed deletion
		try
		{
			new DatasetMeta().execute(context.configuration());
		}
		catch (RuntimeException e)
		{
			e.printStackTrace();
		}
		return true;
	}
}
