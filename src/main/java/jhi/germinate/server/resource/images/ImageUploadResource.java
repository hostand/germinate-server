package jhi.germinate.server.resource.images;

import jakarta.servlet.annotation.MultipartConfig;
import jakarta.servlet.http.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.*;
import jhi.germinate.server.Database;
import jhi.germinate.server.database.codegen.tables.records.*;
import jhi.germinate.server.util.*;
import org.glassfish.jersey.media.multipart.*;
import org.jooq.*;
import org.jooq.Record;

import java.io.File;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.*;
import java.sql.*;
import java.util.Date;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Climates.*;
import static jhi.germinate.server.database.codegen.tables.Germinatebase.*;
import static jhi.germinate.server.database.codegen.tables.Groups.*;
import static jhi.germinate.server.database.codegen.tables.Images.*;
import static jhi.germinate.server.database.codegen.tables.Imagetypes.*;
import static jhi.germinate.server.database.codegen.tables.Phenotypes.*;

@Path("image/upload")
@MultipartConfig
public class ImageUploadResource
{
	@Context
	protected HttpServletRequest  req;
	@Context
	protected HttpServletResponse resp;

	@POST
	@Path("/template")
	@Consumes(MediaType.MULTIPART_FORM_DATA)
	@Produces(MediaType.APPLICATION_JSON)
	@Secured({UserType.ADMIN})
	public Response postTemplateImage(@FormDataParam("image") InputStream fileIs, @FormDataParam("image") FormDataContentDisposition fileDetails)
			throws IOException
	{
		if (req == null)
			return Response.status(Response.Status.BAD_REQUEST).build();

		File folder = new File(new File(PropertyWatcher.get(ServerProperty.DATA_DIRECTORY_EXTERNAL), "images"), ImageResource.ImageType.template.name());
		folder.mkdirs();

		String itemName = fileDetails.getFileName();
		String uuid = UUID.randomUUID().toString();
		String extension = itemName.substring(itemName.lastIndexOf(".") + 1);
		File targetFile = new File(folder, uuid + "." + extension);

		if (!FileUtils.isSubDirectory(folder, targetFile))
			return Response.status(Response.Status.BAD_REQUEST).build();

		Files.copy(fileIs, targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING);

		return Response.ok(targetFile.getName()).build();
	}

	@POST
	@Path("/{referenceTable}/{foreignId:\\d+}")
	@Consumes(MediaType.MULTIPART_FORM_DATA)
	@Produces(MediaType.APPLICATION_JSON)
	@Secured({UserType.DATA_CURATOR})
	public boolean postImage(@PathParam("referenceTable") String referenceTable, @PathParam("foreignId") Integer foreignId, @FormDataParam("imageFiles") InputStream fileIs, @FormDataParam("imageFiles") FormDataContentDisposition fileDetails)
			throws IOException, SQLException
	{
		if (foreignId == null || referenceTable == null || req == null)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return false;
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			ImagetypesRecord imageType = context.selectFrom(IMAGETYPES)
												.where(IMAGETYPES.REFERENCE_TABLE.eq(referenceTable))
												.fetchAny();

			// No image type for this table: nothing to attach the image to
			if (imageType == null)
			{
				resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
				return false;
			}

			// The item the image belongs to: germplasm, traits and (COUSIN) climates and groups
			Record record = null;
			switch (imageType.getReferenceTable())
			{
				case "germinatebase":
					record = context.selectFrom(GERMINATEBASE)
									.where(GERMINATEBASE.ID.eq(foreignId))
									.fetchAny();
					break;
				case "phenotypes":
					record = context.selectFrom(PHENOTYPES)
									.where(PHENOTYPES.ID.eq(foreignId))
									.fetchAny();
					break;
				case "climates":
					record = context.selectFrom(CLIMATES)
									.where(CLIMATES.ID.eq(foreignId))
									.fetchAny();
					break;
				case "groups":
					record = context.selectFrom(GROUPS)
									.where(GROUPS.ID.eq(foreignId))
									.fetchAny();
					break;
			}

			if (record == null)
			{
				resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
				return false;
			}

			File folder = new File(new File(new File(PropertyWatcher.get(ServerProperty.DATA_DIRECTORY_EXTERNAL), "images"), ImageResource.ImageType.database.name()), "upload");
			folder.mkdirs();

			String itemName = fileDetails.getFileName();
			String uuid = UUID.randomUUID().toString();
			String extension = itemName.substring(itemName.lastIndexOf(".") + 1);
			File targetFile = new File(folder, uuid + "." + extension);

			if (!FileUtils.isSubDirectory(folder, targetFile))
			{
				resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
				return false;
			}

			Files.copy(fileIs, targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING);

			// COUSIN: only images the server can read (its thumbnails, its EXIF data): e.g. a WebP image named .png is
			// refused (Unsupported Media Type), its file removed
			if (!isReadableImage(targetFile))
			{
				Files.deleteIfExists(targetFile.toPath());
				resp.sendError(Response.Status.UNSUPPORTED_MEDIA_TYPE.getStatusCode());
				return false;
			}

			Date date = ExifUtils.getCreatedOnOrClosest(targetFile);

			ImagesRecord image = context.newRecord(IMAGES);
			image.setForeignId(foreignId);
			image.setImagetypeId(imageType.getId());
			image.setPath("upload/" + targetFile.getName());
			image.setDescription(targetFile.getName());
			if (date != null)
				image.setCreatedOn(new Timestamp(date.getTime()));
			image.store();

			return true;
		}
	}

	/**
	 * COUSIN: whether the image reader of the server can read the file (JPEG, PNG, GIF, BMP; not WebP)
	 */
	private static boolean isReadableImage(File file)
	{
		try (javax.imageio.stream.ImageInputStream stream = javax.imageio.ImageIO.createImageInputStream(file))
		{
			return stream != null && javax.imageio.ImageIO.getImageReaders(stream).hasNext();
		}
		catch (IOException e)
		{
			return false;
		}
	}
}
