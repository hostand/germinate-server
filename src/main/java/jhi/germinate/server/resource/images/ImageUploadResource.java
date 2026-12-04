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

			// COUSIN: a group has one image, its icon: an SVG (the home page draws it in the colour of the theme), a JPEG or
			// a PNG
			boolean isGroup = Objects.equals(imageType.getReferenceTable(), "groups");
			String groupExtension = extension.toLowerCase(Locale.ROOT);
			boolean isSvg = Objects.equals(groupExtension, "svg");
			if (isGroup && !isSvg && !Arrays.asList("jpg", "jpeg", "png").contains(groupExtension))
			{
				resp.sendError(Response.Status.UNSUPPORTED_MEDIA_TYPE.getStatusCode());
				return false;
			}

			Files.copy(fileIs, targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING);

			if (isGroup)
			{
				// Not an SVG, or an SVG that runs code (scripts, event handlers, embedded HTML); a JPEG or PNG the server cannot
				// read: refused, its file removed
				if (isSvg ? !isSafeSvg(targetFile) : !isReadableImage(targetFile))
				{
					Files.deleteIfExists(targetFile.toPath());
					resp.sendError(Response.Status.UNSUPPORTED_MEDIA_TYPE.getStatusCode());
					return false;
				}

				// The previous image of the group replaced: its records and files removed
				File databaseFolder = folder.getParentFile();
				for (ImagesRecord old : context.selectFrom(IMAGES)
											  .where(IMAGES.IMAGETYPE_ID.eq(imageType.getId()))
											  .and(IMAGES.FOREIGN_ID.eq(foreignId))
											  .fetch())
				{
					File oldFile = new File(databaseFolder, old.getPath());
					if (FileUtils.isSubDirectory(databaseFolder, oldFile))
					{
						Files.deleteIfExists(oldFile.toPath());
						Files.deleteIfExists(new File(oldFile.getParentFile(), "thumbnail-" + oldFile.getName()).toPath());
					}
					old.delete();
				}

				ImagesRecord image = context.newRecord(IMAGES);
				image.setForeignId(foreignId);
				image.setImagetypeId(imageType.getId());
				image.setPath("upload/" + targetFile.getName());
				image.setDescription(((GroupsRecord) record.into(GROUPS)).getName());
				image.store();

				return true;
			}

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
	 * COUSIN: whether the file is an SVG without code: no script, event handler (on...=), javascript: link or embedded
	 * HTML (foreignObject)
	 */
	private static boolean isSafeSvg(File file)
	{
		try
		{
			if (file.length() > 1024 * 1024)
				return false;
			String content = new String(Files.readAllBytes(file.toPath()), java.nio.charset.StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
			if (!content.contains("<svg"))
				return false;
			return !content.contains("<script")
				&& !content.contains("<foreignobject")
				&& !content.contains("javascript:")
				&& !java.util.regex.Pattern.compile("\\son[a-z]+\\s*=").matcher(content).find();
		}
		catch (IOException e)
		{
			return false;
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
