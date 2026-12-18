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
import java.nio.file.Files;
import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Datasets.DATASETS;

/**
 * COUSIN: the shapefile of a trials dataset ({@link CousinShapefile}) from the data upload page.
 */
@Path("import/shapefile")
@Secured(UserType.DATA_CURATOR)
public class CousinShapefileResource extends ContextResource
{
	/** The zip as the body. Checked against the plots of the dataset; stored too without problems, unless checkOnly */
	@POST
	@Consumes(MediaType.APPLICATION_OCTET_STREAM)
	@Produces(MediaType.APPLICATION_JSON)
	public CousinShapefile.Check postShapefile(@QueryParam("datasetId") Integer datasetId, @QueryParam("name") String name, @QueryParam("checkOnly") @DefaultValue("false") boolean checkOnly, InputStream input)
			throws IOException, SQLException
	{
		AuthenticationFilter.UserDetails user = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();
		DataImportMode mode = PropertyWatcher.get(ServerProperty.DATA_IMPORT_MODE, DataImportMode.class);
		if (mode == null || mode == DataImportMode.NONE || (!checkOnly && mode != DataImportMode.IMPORT))
		{
			resp.sendError(Response.Status.SERVICE_UNAVAILABLE.getStatusCode());
			return null;
		}
		if (datasetId == null || StringUtils.isEmpty(name) || name.length() > 255 || !name.toLowerCase(Locale.ROOT).endsWith(".zip"))
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return null;
		}

		File file = File.createTempFile("cousin-shapefile", ".zip");
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			if (!context.fetchExists(DATASETS, DATASETS.ID.eq(datasetId).and(CousinDatasetUpload.appendable(CousinGeotiff.TYPE_TRIALS, user.getId(), user.isAtLeast(UserType.ADMIN)))))
			{
				resp.sendError(Response.Status.FORBIDDEN.getStatusCode());
				return null;
			}

			try (OutputStream output = Files.newOutputStream(file.toPath()))
			{
				byte[] buffer = new byte[64 * 1024];
				long size = 0;
				int read;
				while ((read = input.read(buffer)) > 0)
				{
					size += read;
					if (size > CousinShapefile.MAX_SIZE)
					{
						resp.sendError(Response.Status.REQUEST_ENTITY_TOO_LARGE.getStatusCode());
						return null;
					}
					output.write(buffer, 0, read);
				}
			}

			CousinShapefile.Check check = CousinShapefile.check(context, datasetId, file);
			if (!checkOnly && check.problems.isEmpty())
				CousinShapefile.store(context, datasetId, file, name.trim(), user.getId());
			return check;
		}
		finally
		{
			file.delete();
		}
	}
}
