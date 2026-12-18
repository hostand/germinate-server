package jhi.germinate.server.resource.datasets;

import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.*;
import jhi.germinate.server.database.codegen.tables.pojos.*;
import jhi.germinate.server.database.codegen.tables.records.*;
import jhi.germinate.server.database.pojo.StoryRequirements;
import jhi.germinate.server.resource.*;
import jhi.germinate.server.util.*;
import org.jooq.*;

import java.io.File;
import java.io.*;
import java.sql.*;

import static jhi.germinate.server.database.codegen.tables.Climatedata.CLIMATEDATA;
import static jhi.germinate.server.database.codegen.tables.Datasetmembers.DATASETMEMBERS;
import static jhi.germinate.server.database.codegen.tables.Mapoverlays.MAPOVERLAYS;
import static jhi.germinate.server.database.codegen.tables.Datasets.DATASETS;
import static jhi.germinate.server.database.codegen.tables.Datasettypes.DATASETTYPES;
import static jhi.germinate.server.database.codegen.tables.Licenselogs.LICENSELOGS;
import static jhi.germinate.server.database.codegen.tables.Phenotypedata.PHENOTYPEDATA;
import static jhi.germinate.server.database.codegen.tables.Stories.STORIES;

@Path("dataset")
@Secured(UserType.DATA_CURATOR)
public class DatasetResource extends ContextResource
{
	@POST
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public ViewTableDatasets postDataset(CousinDatasetInput newDataset)
			throws SQLException, IOException
	{
		if (newDataset == null || StringUtils.isEmpty(newDataset.getName()) || newDataset.getExperimentId() == null || newDataset.getDatasettypeId() == null || newDataset.getDatasetStateId() == null)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return null;
		}

		AuthenticationFilter.UserDetails userDetails = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			// COUSIN: the embargo days (internal datasets); an external dataset needs its web address
			boolean external = Boolean.TRUE.equals(newDataset.getIsExternal());
			if (external && !validUrl(newDataset.getHyperlink()))
			{
				resp.sendError(Response.Status.BAD_REQUEST.getStatusCode(), "An external dataset needs a web address (http:// or https://).");
				return null;
			}
			String embargoProblem = external ? null : CousinDatasetEmbargo.problem(newDataset.getEmbargoStart(), newDataset.getEmbargoEnd(), null, null);
			if (embargoProblem != null)
			{
				resp.sendError(Response.Status.BAD_REQUEST.getStatusCode(), embargoProblem);
				return null;
			}

			DatasetsRecord dataset = context.newRecord(DATASETS, newDataset);
			dataset.setCreatedBy(userDetails.getId());
			// COUSIN: the date of creation (the record copies the empty one of the request, which would store NULL)
			if (dataset.getCreatedOn() == null)
				dataset.setCreatedOn(new Timestamp(System.currentTimeMillis()));
			dataset.store();
			CousinDatasetEmbargo.write(context, dataset.getId(), newDataset.getEmbargoStart(), newDataset.getEmbargoEnd(), external);
			// COUSIN: who created it, its Data Submitter
			CousinDatasetUpload.linkSubmitter(context, dataset.getId(), jhi.germinate.server.resource.importers.CousinImportDatasetResource.uploader(userDetails), new Timestamp(System.currentTimeMillis()));

			if (newDataset.getLicenseId() != null)
			{
				LicenselogsRecord license = context.newRecord(LICENSELOGS);
				license.setLicenseId(newDataset.getLicenseId());
				license.setUserId(userDetails.getId());
				license.setAcceptedOn(new Timestamp(System.currentTimeMillis()));
				license.store();
			}

			AuthorizationFilter.refreshUserDatasetInfo(true);

			return DatasetTableResource.getDatasetForId(dataset.getId(), req, userDetails, false);
		}
	}

	@PATCH
	@Path("/{datasetId:\\d+}")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public ViewTableDatasets patchDatasetById(@PathParam("datasetId") Integer datasetId, CousinDatasetInput updatedDataset)
			throws SQLException, IOException
	{
		if (updatedDataset == null || StringUtils.isEmpty(updatedDataset.getName()))
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return null;
		}

		AuthenticationFilter.UserDetails userDetails = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();

		ViewTableDatasets ds = DatasetTableResource.getDatasetForId(datasetId, req, userDetails, false);

		if (ds == null)
		{
			resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
			return null;
		}
		else
		{
			try (Connection conn = Database.getConnection())
			{
				DSLContext context = Database.getContext(conn);

				DatasetsRecord dataset = context.selectFrom(DATASETS).where(DATASETS.ID.eq(ds.getDatasetId())).fetchAny();

				if (dataset == null)
				{
					resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
					return null;
				}

				// COUSIN: its creator and the administrators only (a data curator doesn't change those of the others)
				if (!CousinFileresources.canEdit(userDetails, dataset.getCreatedBy()))
				{
					resp.sendError(Response.Status.FORBIDDEN.getStatusCode());
					return null;
				}

				// COUSIN: the embargo days (internal datasets); only new or changed ones are checked against today
				boolean external = Boolean.TRUE.equals(dataset.getIsExternal());
				if (external && !validUrl(updatedDataset.getHyperlink()))
				{
					resp.sendError(Response.Status.BAD_REQUEST.getStatusCode(), "An external dataset needs a web address (http:// or https://).");
					return null;
				}
				java.time.LocalDate[] stored = CousinDatasetEmbargo.read(context, dataset.getId());
				String embargoProblem = external ? null : CousinDatasetEmbargo.problem(updatedDataset.getEmbargoStart(), updatedDataset.getEmbargoEnd(), stored[0], stored[1]);
				if (embargoProblem != null)
				{
					resp.sendError(Response.Status.BAD_REQUEST.getStatusCode(), embargoProblem);
					return null;
				}

				dataset.setName(updatedDataset.getName());
				dataset.setDescription(updatedDataset.getDescription());
				dataset.setLicenseId(updatedDataset.getLicenseId());
				dataset.setExperimentId(updatedDataset.getExperimentId());
				dataset.setDateStart(updatedDataset.getDateStart());
				dataset.setDateEnd(updatedDataset.getDateEnd());
				dataset.setDatasetStateId(updatedDataset.getDatasetStateId());
				dataset.setHyperlink(updatedDataset.getHyperlink());
				// COUSIN: an external dataset holds no data here, so its type may change (internal ones keep theirs: their data is of that type)
				if (external && updatedDataset.getDatasettypeId() != null)
				{
					if (context.fetchExists(DATASETTYPES, DATASETTYPES.ID.eq(updatedDataset.getDatasettypeId())))
						dataset.setDatasettypeId(updatedDataset.getDatasettypeId());
					else
					{
						resp.sendError(Response.Status.BAD_REQUEST.getStatusCode(), "Unknown dataset type.");
						return null;
					}
				}
				dataset.store();
				CousinDatasetEmbargo.write(context, dataset.getId(), updatedDataset.getEmbargoStart(), updatedDataset.getEmbargoEnd(), external);
				// COUSIN: its Data Submitter made again from the Gatekeeper data of its creator (institution included)
				if (dataset.getCreatedBy() != null)
					CousinDatasetUpload.linkSubmitter(context, dataset.getId(), jhi.germinate.server.resource.importers.CousinImportDatasetResource.uploader(dataset.getCreatedBy()), new Timestamp(System.currentTimeMillis()), true);

				// COUSIN: its resources take its state
				CousinFileresources.syncWithDatasets(context);

				AuthorizationFilter.refreshUserDatasetInfo(true);

				return DatasetTableResource.getDatasetForId(dataset.getId(), req, userDetails, false);
			}
		}
	}

	@DELETE
	@Path("/{datasetId:\\d+}")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public boolean deleteDatasetById(@PathParam("datasetId") Integer datasetId)
			throws IOException, SQLException
	{
		if (datasetId == null)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return false;
		}

		AuthenticationFilter.UserDetails userDetails = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();

		ViewTableDatasets ds = DatasetTableResource.getDatasetForId(datasetId, req, userDetails, false);

		if (ds == null)
		{
			resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
			return false;
		}
		else
		{
			try (Connection conn = Database.getConnection())
			{
				DSLContext context = Database.getContext(conn);

				// COUSIN: its creator and the administrators only
				Integer createdBy = context.select(DATASETS.CREATED_BY).from(DATASETS).where(DATASETS.ID.eq(datasetId)).fetchOne(DATASETS.CREATED_BY);
				if (!CousinFileresources.canEdit(userDetails, createdBy))
				{
					resp.sendError(Response.Status.FORBIDDEN.getStatusCode());
					return false;
				}

				// COUSIN: the files of its map overlays (GeoTIFFs; their rows go with the dataset)
				java.util.List<Integer> overlayIds = context.select(MAPOVERLAYS.ID).from(MAPOVERLAYS).where(MAPOVERLAYS.DATASET_ID.eq(datasetId)).fetch(MAPOVERLAYS.ID);

				context.deleteFrom(DATASETS).where(DATASETS.ID.eq(datasetId)).execute();

				CousinGeotiff.deleteFiles(overlayIds);

				ResourceUtils.resetAutoincrement(context, DATASETMEMBERS);

				// Get the source file
				File sourceFile = null;

				switch (ds.getDatasetType())
				{
					case "genotype":
						if (ds.getSourceFile() != null)
						{
							sourceFile = ResourceUtils.getFromExternal(resp, ds.getSourceFile(), "data", "genotypes");
							File transposed = new File(sourceFile.getParentFile(), "transposed-" + sourceFile.getName());

							if (transposed.exists() && transposed.isFile())
								transposed.delete();
						}
						break;
					case "allelefreq":
						if (ds.getSourceFile() != null)
						{
							sourceFile = ResourceUtils.getFromExternal(resp, ds.getSourceFile(), "data", "allelefreq");
						}
						break;
					case "climate":
						ResourceUtils.resetAutoincrement(context, CLIMATEDATA);
						break;
					case "trials":
						ResourceUtils.resetAutoincrement(context, PHENOTYPEDATA);
						break;
				}

				if (sourceFile != null && sourceFile.exists() && sourceFile.isFile())
					sourceFile.delete();

				// Update data stories if required
				Result<StoriesRecord> stories = context.selectFrom(STORIES).where(STORIES.REQUIREMENTS.isNotNull()).fetch();
				for (StoriesRecord story : stories)
				{
					StoryRequirements requirements = story.getRequirements();
					// Check if the story requires any datasets
					if (!CollectionUtils.isEmpty(requirements.getDatasetIds()))
					{
						// Check if this dataset is required
						if (requirements.getDatasetIds().remove(datasetId))
						{
							// We have to set the requirements again here, for jOOQ to notice a change in the data.
							story.setRequirements(requirements);
							story.store(STORIES.REQUIREMENTS);
						}
					}
				}

				AuthorizationFilter.refreshUserDatasetInfo(true);

				return true;
			}
		}
	}

	/** COUSIN: a web address (http or https, a host), the address of an external dataset */
	private static boolean validUrl(String value)
	{
		return !StringUtils.isEmpty(value) && value.trim().matches("(?i)^https?://(localhost|[^\\s/?#]+\\.[^\\s/?#]+)(:\\d+)?([/?#]\\S*)?$");
	}
}
