package jhi.germinate.server.resource.fileresource;

import jakarta.annotation.security.PermitAll;
import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.*;
import jhi.germinate.server.database.codegen.tables.pojos.ViewTableFileresources;
import jhi.germinate.server.database.codegen.tables.records.*;
import jhi.germinate.server.resource.*;
import jhi.germinate.server.resource.datasets.DatasetTableResource;
import jhi.germinate.server.util.*;
import org.jooq.*;
import org.jooq.impl.DSL;

import java.io.*;
import java.io.File;
import java.nio.file.Files;
import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Datasetfileresources.*;
import static jhi.germinate.server.database.codegen.tables.Fileresources.*;
import static jhi.germinate.server.database.codegen.tables.Fileresourcetypes.*;

@Path("fileresource")
public class FileResourceResource extends ContextResource
{
	@PUT
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	@Secured({UserType.DATA_CURATOR})
	public Integer putFileResource(CousinFileresources.Fileresource fileResource)
		throws IOException, SQLException
	{
		AuthenticationFilter.UserDetails userDetails = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();

		// COUSIN: the id of the new resource instead of true (the client adds the poster of a video to it)
		if (fileResource == null || fileResource.getFileresourceId() != null || fileResource.getFileresourcetypeId() == null || StringUtils.isEmpty(fileResource.getFileresourcePath()) || StringUtils.isEmpty(fileResource.getFileresourceName()))
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return null;
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			FileresourcetypesRecord type = context.selectFrom(FILERESOURCETYPES)
												  .where(FILERESOURCETYPES.ID.eq(fileResource.getFileresourcetypeId()))
												  .fetchAny();

			// COUSIN: the state (public, private, hidden; none given: public)
			Integer stateId = StringUtils.isEmpty(fileResource.getFileresourceState()) ? CousinFileresources.getStateId(context, CousinFileresources.PUBLIC) : CousinFileresources.getStateId(context, fileResource.getFileresourceState());
			if (stateId == null)
			{
				resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
				return null;
			}

			// Get the file reference from the tmp directory
			File source = new File(new File(System.getProperty("java.io.tmpdir")), fileResource.getFileresourcePath());

			// If the type doesn't exist or the source file isn't available fail
			if (type == null || !source.exists() || !source.isFile())
			{
				resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
				return null;
			}

			// Get the target location for this file
			File target = ResourceUtils.getFromExternal(resp, fileResource.getFileresourcePath(), "data", "download", Integer.toString(type.getId()));
			target.getParentFile().mkdirs();

			try
			{
				// Move the file from the temp directory to the actual Germinate directory
				Files.move(source.toPath(), target.toPath());
			}
			catch (IOException e)
			{
				// If the operation fails, delete the source.
				source.delete();
				e.printStackTrace();
				resp.sendError(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode());
				return null;
			}

			// If we get here the file was successfully found and moved
			FileresourcesRecord record = context.newRecord(FILERESOURCES);
			record.setName(fileResource.getFileresourceName());
			record.setPath(target.getName());
			record.setFilesize(target.length());
			record.setDescription(fileResource.getFileresourceDescription());
			record.setFileresourcetypeId(type.getId());
			record.setCreatedOn(new Timestamp(System.currentTimeMillis()));
			record.setUpdatedOn(new Timestamp(System.currentTimeMillis()));
			record.store();

			// COUSIN: its state and its creator; private: the creator gets the permission (as the imports of datasets)
			context.update(FILERESOURCES)
				   .set(CousinFileresources.STATE_ID, stateId)
				   .set(CousinFileresources.CREATED_BY, userDetails == null ? null : userDetails.getId())
				   .where(FILERESOURCES.ID.eq(record.getId()))
				   .execute();
			if (userDetails != null && CousinFileresources.PRIVATE.equalsIgnoreCase(fileResource.getFileresourceState()))
				context.insertInto(CousinFileresources.PERMISSIONS, CousinFileresources.PERMISSIONS_FILERESOURCE_ID, CousinFileresources.PERMISSIONS_USER_ID)
					   .values(record.getId(), userDetails.getId())
					   .execute();

			if (!CollectionUtils.isEmpty(fileResource.getDatasetIds()))
			{
				List<Integer> requestedIds = AuthorizationFilter.restrictDatasetIds(req, (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal(), null, fileResource.getDatasetIds(), true);

				for (Integer datasetId : requestedIds)
				{
					DatasetfileresourcesRecord fileRes = context.newRecord(DATASETFILERESOURCES);
					fileRes.setDatasetId(datasetId);
					fileRes.setFileresourceId(record.getId());
					fileRes.setCreatedOn(new Timestamp(System.currentTimeMillis()));
					fileRes.setUpdatedOn(new Timestamp(System.currentTimeMillis()));
					fileRes.store();
				}
			}

			// COUSIN: linked to datasets, it takes their state
			CousinFileresources.syncWithDatasets(context);

			return record.getId();
		}
	}

	/**
	 * COUSIN: edits a resource: its name (required), description, state (public, private, hidden) and datasets, and its
	 * file when a new one was uploaded (fileresourcePath: the name given by the upload, POST fileresource; empty or the
	 * current one: the file stays). The type can't change (another one given: 400). The created on date becomes the date
	 * of the edit. The datasets the user can't see keep their link. A new file: the old one (and the poster of a video)
	 * deleted only once the resource is saved; the save failing, the new file is deleted and the old one stays.
	 */
	@PATCH
	@Path("/{fileResourceId:\\d+}")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	@Secured({UserType.DATA_CURATOR})
	public boolean patchFileResource(@PathParam("fileResourceId") Integer fileResourceId, CousinFileresources.Fileresource fileResource)
		throws IOException, SQLException
	{
		AuthenticationFilter.UserDetails userDetails = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();

		if (fileResourceId == null || fileResource == null || (fileResource.getFileresourceId() != null && !Objects.equals(fileResource.getFileresourceId(), fileResourceId)) || StringUtils.isEmpty(fileResource.getFileresourceName()))
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return false;
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			FileresourcesRecord record = context.selectFrom(FILERESOURCES)
												.where(FILERESOURCES.ID.eq(fileResourceId))
												.and(CousinFileresources.visible(FILERESOURCES.ID, userDetails))
												.fetchAny();

			if (record == null)
			{
				resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
				return false;
			}

			// Its creator and the administrators only
			if (!CousinFileresources.canEdit(userDetails, CousinFileresources.getCreatedBy(context, fileResourceId)))
			{
				resp.sendError(Response.Status.FORBIDDEN.getStatusCode());
				return false;
			}

			// The type can't change
			if (fileResource.getFileresourcetypeId() != null && !Objects.equals(fileResource.getFileresourcetypeId(), record.getFileresourcetypeId()))
			{
				resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
				return false;
			}

			Integer stateId = null;
			if (!StringUtils.isEmpty(fileResource.getFileresourceState()))
			{
				stateId = CousinFileresources.getStateId(context, fileResource.getFileresourceState());
				if (stateId == null)
				{
					resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
					return false;
				}
			}

			// A new file: from the tmp directory to the folder of the type (the old one deleted after the save, below)
			File newFile = null;
			File oldFile = null;
			String newPath = fileResource.getFileresourcePath();
			if (!StringUtils.isEmpty(newPath) && !Objects.equals(newPath, record.getPath()))
			{
				File source = new File(new File(System.getProperty("java.io.tmpdir")), newPath);
				if (!source.exists() || !source.isFile())
				{
					resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
					return false;
				}

				File target = ResourceUtils.getFromExternal(resp, newPath, "data", "download", Integer.toString(record.getFileresourcetypeId()));
				target.getParentFile().mkdirs();

				try
				{
					Files.move(source.toPath(), target.toPath());
				}
				catch (IOException e)
				{
					source.delete();
					e.printStackTrace();
					resp.sendError(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode());
					return false;
				}

				newFile = target;
				if (!StringUtils.isEmpty(record.getPath()))
					oldFile = ResourceUtils.getFromExternal(resp, record.getPath(), "data", "download", Integer.toString(record.getFileresourcetypeId()));

				record.setPath(target.getName());
				record.setFilesize(target.length());
			}

			Timestamp now = new Timestamp(System.currentTimeMillis());
			record.setName(fileResource.getFileresourceName().trim());
			record.setDescription(fileResource.getFileresourceDescription());
			record.setCreatedOn(now);
			record.setUpdatedOn(now);

			try
			{
				record.store();

				if (stateId != null)
					context.update(FILERESOURCES)
						   .set(CousinFileresources.STATE_ID, stateId)
						   .where(FILERESOURCES.ID.eq(record.getId()))
						   .execute();
			}
			catch (RuntimeException e)
			{
				// Not saved: the new file goes, the resource keeps the old one
				if (newFile != null && newFile.exists())
					newFile.delete();
				throw e;
			}

			// Saved: the old file and the poster made from it (a video) deleted
			if (newFile != null)
			{
				if (oldFile != null && oldFile.exists() && oldFile.isFile() && !oldFile.equals(newFile))
					oldFile.delete();
				FileResourcePosterResource.deletePoster(record.getId());
			}

			// The datasets: those the user can see replaced by the ones given (null: unchanged)
			if (fileResource.getDatasetIds() != null)
			{
				List<Integer> visibleIds = AuthorizationFilter.getDatasetIds(req, userDetails, null, true);
				List<Integer> requestedIds = CollectionUtils.isEmpty(fileResource.getDatasetIds()) ? new ArrayList<>() : AuthorizationFilter.restrictDatasetIds(req, userDetails, null, fileResource.getDatasetIds(), true);

				context.deleteFrom(DATASETFILERESOURCES)
					   .where(DATASETFILERESOURCES.FILERESOURCE_ID.eq(record.getId()))
					   .and(DATASETFILERESOURCES.DATASET_ID.in(visibleIds))
					   .execute();

				for (Integer datasetId : requestedIds)
				{
					DatasetfileresourcesRecord fileRes = context.newRecord(DATASETFILERESOURCES);
					fileRes.setDatasetId(datasetId);
					fileRes.setFileresourceId(record.getId());
					fileRes.setCreatedOn(now);
					fileRes.setUpdatedOn(now);
					fileRes.store();
				}
			}

			// Linked to datasets: their state (the one given is for a resource without dataset)
			CousinFileresources.syncWithDatasets(context);

			return true;
		}
	}

	@GET
	@Path("/{fileResourceId:\\d+}/download")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces("*/*")
	public Response getFileResourceDownload(@PathParam("fileResourceId") Integer fileResourceId, @QueryParam("token") String token, @HeaderParam("Range") String range) throws IOException, SQLException {
		// IMPORTANT: This needs to be here, because we are using a specific URL token to fetch this
		AuthenticationFilter.UserDetails userDetails = AuthenticationFilter.getDetailsFromUrlToken(token);
		if (userDetails == null) {
			userDetails = new AuthenticationFilter.UserDetails(-1000, token, token, UserType.UNKNOWN, AuthenticationFilter.AGE);
		}
		return getFileResourceInternal(fileResourceId, userDetails, range);
	}

	@GET
	@Path("/{fileResourceId:[0-9]+}{fileExtension:.?[a-zA-Z]*}")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces("*/*")
	@Secured
	@PermitAll
	public Response getFileResource(@PathParam("fileResourceId") Integer fileResourceId, @HeaderParam("Range") String range)
		throws IOException, SQLException
	{
		return getFileResourceInternal(fileResourceId, (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal(), range);
	}

	/**
	 * COUSIN: a part of the file when asked for (HTTP Range "bytes=start-end", "bytes=start-" or "bytes=-suffix"; one
	 * range), so that videos (their index, a frame, a seek) and PDFs are read without downloading the whole file. Several
	 * ranges: the whole file. A range outside the file: 416.
	 */
	private Response getFileResourceInternal(Integer fileResourceId, AuthenticationFilter.UserDetails userDetails, String range)
			throws IOException, SQLException
	{
		List<Integer> datasetIds = AuthorizationFilter.getDatasetIds(req, userDetails, null, true);

		if (fileResourceId == null)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return null;
		}

		try (Connection conn = Database.getConnection())
		{
			// Check whether there isn't a dataset linked to this resource OR whether the user has access to that dataset
			Condition cond = DSL.notExists(DSL.selectOne().from(DATASETFILERESOURCES).where(DATASETFILERESOURCES.FILERESOURCE_ID.eq(FILERESOURCES.ID)))
								.or(DSL.exists(DSL.selectOne().from(DATASETFILERESOURCES).where(DATASETFILERESOURCES.FILERESOURCE_ID.eq(FILERESOURCES.ID).and(DATASETFILERESOURCES.DATASET_ID.in(datasetIds)))))
								// COUSIN: and its state (public, private, hidden) lets the user see it
								.and(CousinFileresources.visible(FILERESOURCES.ID, userDetails));
			DSLContext context = Database.getContext(conn);
			FileresourcesRecord record = context.selectFrom(FILERESOURCES)
												.where(FILERESOURCES.ID.eq(fileResourceId).and(cond))
												.fetchAny();

			if (record == null)
			{
				resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
				return null;
			}

			File resultFile = ResourceUtils.getFromExternal(resp, record.getPath(), "data", "download", Integer.toString(record.getFileresourcetypeId()));

			if (!resultFile.exists() || !resultFile.isFile())
			{
				resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
				return null;
			}

			String filename = resultFile.getName();

			String type = Files.probeContentType(resultFile.toPath());
			filename = record.getName().replaceAll("[^a-zA-Z0-9-_.]", "-") + filename.substring(filename.lastIndexOf("."));

			if (StringUtils.isEmpty(type))
				type = "*/*";

			long length = resultFile.length();
			String disposition = "attachment;filename= \"" + filename + "\"";

			if (!StringUtils.isEmpty(range) && range.startsWith("bytes=") && !range.contains(","))
			{
				long[] bounds = parseRange(range.substring(6).trim(), length);

				if (bounds == null)
				{
					return Response.status(416)
								   .header("Content-Range", "bytes */" + length)
								   .header("Accept-Ranges", "bytes")
								   .build();
				}

				final long start = bounds[0];
				final long count = bounds[1] - bounds[0] + 1;
				StreamingOutput part = output -> {
					try (RandomAccessFile raf = new RandomAccessFile(resultFile, "r"))
					{
						raf.seek(start);
						byte[] buffer = new byte[64 * 1024];
						long left = count;
						while (left > 0)
						{
							int read = raf.read(buffer, 0, (int) Math.min(buffer.length, left));
							if (read < 0)
								break;
							output.write(buffer, 0, read);
							left -= read;
						}
					}
					catch (IOException e)
					{
						// The client stopped reading (e.g. a video seeking elsewhere): nothing to do
					}
				};

				return Response.status(Response.Status.PARTIAL_CONTENT)
							   .entity(part)
							   .type(type)
							   .header("content-disposition", disposition)
							   .header("Accept-Ranges", "bytes")
							   .header("Content-Range", "bytes " + bounds[0] + "-" + bounds[1] + "/" + length)
							   .header("content-length", count)
							   .build();
			}

			return Response.ok(resultFile)
						   .type(type)
						   .header("content-disposition", disposition)
						   .header("Accept-Ranges", "bytes")
						   .header("content-length", length)
						   .build();
		}
	}


	@DELETE
	@Path("/{fileResourceId:\\d+}")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	@Secured({UserType.DATA_CURATOR})
	public boolean deleteFileResource(@PathParam("fileResourceId") Integer fileResourceId)
		throws IOException, SQLException
	{
		if (fileResourceId == null)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return false;
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			FileresourcesRecord fileResource = context.selectFrom(FILERESOURCES)
													  .where(FILERESOURCES.ID.eq(fileResourceId))
													  // COUSIN: one the user sees, and created by them (administrators: any)
													  .and(CousinFileresources.visible(FILERESOURCES.ID, (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal()))
													  .fetchAny();

			if (fileResource != null && !CousinFileresources.canEdit((AuthenticationFilter.UserDetails) securityContext.getUserPrincipal(), CousinFileresources.getCreatedBy(context, fileResourceId)))
			{
				resp.sendError(Response.Status.FORBIDDEN.getStatusCode());
				return false;
			}

			if (fileResource != null)
			{
				String path = fileResource.getPath();

				if (!StringUtils.isEmpty(path))
				{
					File file = ResourceUtils.getFromExternal(resp, path, "data", "download", Integer.toString(fileResource.getFileresourcetypeId()));

					if (file.exists() && file.isFile())
						file.delete();
				}

				// COUSIN: the poster of a video
				FileResourcePosterResource.deletePoster(fileResource.getId());

				return fileResource.delete() > 0;
			}

			return false;
		}
	}

	// The first and last byte of a range ("start-end", "start-", "-suffix") of a file of this length; null when outside it
	private static long[] parseRange(String spec, long length)
	{
		try
		{
			int dash = spec.indexOf('-');
			if (dash < 0 || length == 0)
				return null;
			String first = spec.substring(0, dash).trim();
			String last = spec.substring(dash + 1).trim();
			long start;
			long end;
			if (first.isEmpty())
			{
				long suffix = Long.parseLong(last);
				if (suffix <= 0)
					return null;
				start = Math.max(0, length - suffix);
				end = length - 1;
			}
			else
			{
				start = Long.parseLong(first);
				end = last.isEmpty() ? length - 1 : Math.min(Long.parseLong(last), length - 1);
			}
			if (start < 0 || start >= length || end < start)
				return null;
			return new long[]{start, end};
		}
		catch (NumberFormatException e)
		{
			return null;
		}
	}
}
