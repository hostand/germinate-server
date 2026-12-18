package jhi.germinate.server.resource.importers;

import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.*;
import jhi.germinate.server.*;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;
import org.jooq.DSLContext;

import java.io.*;
import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Datasets.DATASETS;

/**
 * COUSIN: the GeoTIFFs of the data upload page ({@link CousinGeotiff}): each file sent and converted, then all stored.
 */
@Path("import/geotiff")
@Secured(UserType.DATA_CURATOR)
public class CousinGeotiffResource extends ContextResource
{
	private AuthenticationFilter.UserDetails user()
	{
		return (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();
	}

	/** Uploads are allowed and GDAL is on; else answered */
	private boolean refused()
			throws IOException
	{
		DataImportMode mode = PropertyWatcher.get(ServerProperty.DATA_IMPORT_MODE, DataImportMode.class);
		if (mode != null && mode != DataImportMode.NONE && CousinGdal.isEnabled())
			return false;
		resp.sendError(Response.Status.SERVICE_UNAVAILABLE.getStatusCode());
		return true;
	}

	/** The file as the body: its id, the conversion goes on in the background */
	@POST
	@Path("/file")
	@Consumes(MediaType.APPLICATION_OCTET_STREAM)
	@Produces(MediaType.APPLICATION_JSON)
	public Map<String, String> postFile(@QueryParam("name") String name, InputStream input)
			throws IOException
	{
		if (refused())
			return null;
		if (StringUtils.isEmpty(name) || !name.toLowerCase(Locale.ROOT).matches(".*\\.tiff?"))
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return null;
		}
		// Known before the file comes in
		if (CousinGdal.isTooLarge(req.getContentLengthLong()))
		{
			resp.sendError(Response.Status.REQUEST_ENTITY_TOO_LARGE.getStatusCode());
			return null;
		}
		return Map.of("uuid", CousinGeotiff.receive(input, name, user().getId()));
	}

	/** { status: converting | ready | failed, reason: noCoordinates | unreadable | tooLarge | error, preview: the image, small } */
	@GET
	@Path("/file/{uuid}")
	@Produces(MediaType.APPLICATION_JSON)
	public Map<String, Object> getFile(@PathParam("uuid") String uuid)
			throws IOException
	{
		CousinGeotiff.State state = CousinGeotiff.state(uuid, user().getId());
		if (state == null)
		{
			resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
			return null;
		}
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("status", state.status);
		if (state.reason != null)
			result.put("reason", state.reason);
		if ("ready".equals(state.status))
			result.put("preview", "data:image/png;base64," + Base64.getEncoder().encodeToString(CousinGeotiff.preview(uuid)));
		return result;
	}

	@DELETE
	@Path("/file/{uuid}")
	@Produces(MediaType.APPLICATION_JSON)
	public boolean deleteFile(@PathParam("uuid") String uuid)
			throws IOException
	{
		if (CousinGeotiff.state(uuid, user().getId()) == null)
			return false;
		CousinGeotiff.delete(uuid);
		return true;
	}

	/** Of a climate or trials dataset the user can add to: its variables with data and the names of its images */
	@GET
	@Path("/dataset/{datasetId:\\d+}")
	@Produces(MediaType.APPLICATION_JSON)
	public Map<String, Object> getDataset(@PathParam("datasetId") Integer datasetId)
			throws IOException, SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			Integer type = context.select(DATASETS.DATASETTYPE_ID).from(DATASETS)
								  .where(DATASETS.ID.eq(datasetId))
								  .and(CousinDatasetUpload.editableBy(user().getId(), user().isAtLeast(UserType.ADMIN)))
								  .and(DATASETS.DATASETTYPE_ID.in(CousinGeotiff.TYPE_CLIMATE, CousinGeotiff.TYPE_TRIALS))
								  .fetchOne(DATASETS.DATASETTYPE_ID);
			if (type == null)
			{
				resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
				return null;
			}
			return Map.of("variables", CousinGeotiff.variables(context, datasetId, type), "imageNames", CousinGeotiff.names(context, datasetId));
		}
	}

	/** Stores the images: all of them or none */
	@POST
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Boolean postImages(CousinGeotiff.Request request)
			throws IOException, SQLException
	{
		DataImportMode mode = PropertyWatcher.get(ServerProperty.DATA_IMPORT_MODE, DataImportMode.class);
		if (refused())
			return null;
		// Only checks allowed
		if (mode != DataImportMode.IMPORT)
		{
			resp.sendError(Response.Status.SERVICE_UNAVAILABLE.getStatusCode());
			return null;
		}

		try (Connection conn = Database.getConnection())
		{
			String problem = CousinGeotiff.store(Database.getContext(conn), request, user().getId(), user().isAtLeast(UserType.ADMIN));
			if (CousinGeotiff.NAME_EXISTS.equals(problem))
			{
				resp.sendError(Response.Status.CONFLICT.getStatusCode());
				return null;
			}
			if (problem != null)
			{
				resp.sendError(Response.Status.BAD_REQUEST.getStatusCode(), problem);
				return null;
			}
			return true;
		}
	}
}
