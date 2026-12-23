package jhi.germinate.server.resource.importers;

import jakarta.servlet.annotation.MultipartConfig;
import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.AsyncExportResult;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.AuthenticationFilter;
import jhi.germinate.server.database.codegen.enums.DataImportJobsDatatype;
import jhi.germinate.server.database.pojo.DataOrientation;
import jhi.germinate.server.resource.*;
import jhi.germinate.server.util.*;
import org.glassfish.jersey.media.multipart.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;

@Path("import/template/file")
@Secured
@MultipartConfig
public class ImportJobUploadResource extends ContextResource
{
	@POST
	@Consumes(MediaType.MULTIPART_FORM_DATA)
	@Produces(MediaType.APPLICATION_JSON)
	@Secured({UserType.DATA_CURATOR})
	public List<AsyncExportResult> accept(@QueryParam("update") Boolean isUpdate, @QueryParam("dataOrientation") @DefaultValue("GENOTYPE_GERMPLASM_BY_MARKER") DataOrientation dataOrientation, @QueryParam("type") String type, @QueryParam("datasetId") Integer datasetId, @QueryParam("datasetStateId") Integer datasetStateId, @QueryParam("userGroupIds") List<Integer> userGroupIds, @FormDataParam("fileToUpload") InputStream fileIs, @FormDataParam("fileToUpload") FormDataContentDisposition fileDetails, @FormDataParam("cousinDataset") String cousinDataset)
		throws IOException
	{
		AuthenticationFilter.UserDetails userDetails = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();

		DataImportJobsDatatype dataType;

		try
		{
			dataType = DataImportJobsDatatype.valueOf(type);
		}
		catch (Exception e)
		{
			dataType = null;
		}

		// COUSIN: the GeoTIFFs have their own upload (CousinGeotiffResource), not the zip with a spreadsheet any more
		if (dataType == DataImportJobsDatatype.geotiff)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode(), "GeoTIFFs are uploaded as .tif files on the data upload page.");
			return null;
		}

		// COUSIN: the shapefiles too (CousinShapefileResource): checked and stored at once
		if (dataType == DataImportJobsDatatype.shapefile)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode(), "Shapefiles are uploaded on the data upload page.");
			return null;
		}

		try
		{
			String uuid = UUID.randomUUID().toString();
			// Get the target folder for all generated files
			File asyncFolder = ResourceUtils.getFromExternal(null, uuid, "async");
			asyncFolder.mkdirs();
			String itemName = fileDetails.getFileName();
			String extension = itemName.substring(itemName.lastIndexOf(".") + 1);
			File targetFile = new File(asyncFolder, uuid + "." + extension);

			if (!FileUtils.isSubDirectory(asyncFolder, targetFile)) {
				resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
				return null;
			}

			// COUSIN: the dataset given on the page (pedigree): checked and kept with the job, created by the import
			Integer datasettypeId = CousinImportDatasetResource.datasettypeOf(type);
			if (datasettypeId != null)
			{
				CousinDatasetUpload upload = CousinDatasetUpload.parse(cousinDataset);
				if (upload == null)
				{
					resp.sendError(Response.Status.BAD_REQUEST.getStatusCode(), "No dataset given: choose one or add a new one.");
					return null;
				}
				upload.datasettypeId = datasettypeId;
				upload.subject = Character.toUpperCase(type.charAt(0)) + type.substring(1);
				upload.format = extension.equalsIgnoreCase("xlsx") ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" : "application/octet-stream";
				upload.admin = userDetails.isAtLeast(UserType.ADMIN);
				upload.uploader = CousinImportDatasetResource.uploader(userDetails);
				if (upload.datasetUrl != null && !upload.datasetUrl.matches("https?://\\S+"))
					upload.datasetUrl = null;

				// Genotype: a new dataset only (one genotype file per dataset)
				if (datasettypeId == 1 && !upload.legacy && upload.datasetId != null)
				{
					resp.sendError(Response.Status.BAD_REQUEST.getStatusCode(), "Genotypes go into a new dataset only.");
					return null;
				}

				// Trials, climate and genotype (Excel), a file of the legacy template (confirmed on the page): as Germinate imports it, with the state of the page
				if (upload.legacy && (datasettypeId == 3 || datasettypeId == 5 || (datasettypeId == 1 && "xlsx".equalsIgnoreCase(extension))))
				{
					upload.datasetId = null;
					upload.dataset = null;
					upload.collaborators = new java.util.ArrayList<>();
					if (datasetStateId == null || datasetStateId < CousinDatasetUpload.STATE_PUBLIC || datasetStateId > CousinDatasetUpload.STATE_HIDDEN)
						datasetStateId = CousinDatasetUpload.STATE_PUBLIC;
					upload.write(asyncFolder);
				}
				else
				{
				try (java.sql.Connection conn = jhi.germinate.server.Database.getConnection())
				{
					List<String> problems = upload.problems(jhi.germinate.server.Database.getContext(conn));
					if (!problems.isEmpty())
					{
						resp.sendError(Response.Status.BAD_REQUEST.getStatusCode(), String.join(" ", problems));
						return null;
					}
				}
				catch (java.sql.SQLException e)
				{
					e.printStackTrace();
					resp.sendError(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode());
					return null;
				}

				upload.write(asyncFolder);
				// The state of the new dataset: its permissions once imported (CousinImportPermissions)
				datasetStateId = upload.datasetId == null ? upload.dataset.datasetStateId : null;
				}
			}

			Files.copy(fileIs, targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING);

			// COUSIN: userGroupIds: the user groups given the permission on the datasets of the import (not public)
			return DataImportRunner.checkData(dataType, userDetails, uuid, targetFile, itemName, isUpdate, dataOrientation, datasetId, datasetStateId, userGroupIds);
		}
		catch (GerminateException e)
		{
			resp.sendError(e.getStatus().getStatusCode(), e.getMessage());
			return null;
		}
	}
}
