package jhi.germinate.server.resource.images;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.CarouselConfig;
import jhi.germinate.resource.enums.*;
import jhi.germinate.server.*;
import jhi.germinate.server.database.codegen.tables.pojos.*;
import jhi.germinate.server.database.codegen.tables.records.ImagesRecord;
import jhi.germinate.server.resource.ResourceUtils;
import jhi.germinate.server.util.*;
import net.coobird.thumbnailator.Thumbnails;
import org.apache.commons.io.IOUtils;
import org.glassfish.jersey.media.multipart.*;
import org.jooq.DSLContext;

import java.io.*;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.stream.Collectors;

import static jhi.germinate.server.database.codegen.tables.Images.IMAGES;
import static jhi.germinate.server.database.codegen.tables.ViewTableImages.VIEW_TABLE_IMAGES;

@Path("image")
public class ImageResource
{
	@Context
	protected HttpServletResponse resp;

	@PATCH
	@Path("/{imageId:\\d+}")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	@Secured({UserType.DATA_CURATOR})
	public boolean patchImage(ViewTableImages imageToPatch, @PathParam("imageId") Integer imageId)
			throws IOException, SQLException
	{
		if (imageId == null || imageToPatch == null || !Objects.equals(imageId, imageToPatch.getImageId()))
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return false;
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			ImagesRecord image = context.selectFrom(IMAGES)
										.where(IMAGES.ID.eq(imageId))
										.fetchAny();

			if (image == null)
			{
				resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
				return false;
			}

			image.setDescription(imageToPatch.getImageDescription());
			image.setIsReference(imageToPatch.getImageIsReference());
			image.setUpdatedOn(new Timestamp(System.currentTimeMillis()));
			return image.store() > 0;
		}
	}

	@POST
	@Path("/carousel")
	@Consumes(MediaType.MULTIPART_FORM_DATA)
	@Produces(MediaType.APPLICATION_JSON)
	@Secured(UserType.ADMIN)
	public boolean postTemplateImage(@FormDataParam("locales") List<String> locales, @FormDataParam("imageFile") InputStream fileIs, @FormDataParam("imageFile") FormDataContentDisposition fileDetails)
			throws IOException
	{
		if (CollectionUtils.isEmpty(locales))
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return false;
		}

		File folder = new File(new File(PropertyWatcher.get(ServerProperty.DATA_DIRECTORY_EXTERNAL), "images"), ImageType.template.name());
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

		// Read the carousel.json file
		File configFile = ResourceUtils.getFromExternal(resp, "carousel.json", "template");

		CarouselConfig config;
		Gson gson = new Gson();
		Type type = new TypeToken<CarouselConfig>()
		{
		}.getType();
		if (configFile.exists())
		{
			try (Reader br = new InputStreamReader(new FileInputStream(configFile), StandardCharsets.UTF_8))
			{
				config = gson.fromJson(br, type);
			}
		}
		else
		{
			config = new CarouselConfig();

			locales.forEach(l -> config.put(l, new ArrayList<>()));
		}

		locales.forEach(l -> config.get(l).add(new CarouselConfig.ImageConfig().setName(targetFile.getName()).setText("")));

		// Write the file back
		try (Writer writer = new OutputStreamWriter(new FileOutputStream(configFile), StandardCharsets.UTF_8))
		{
			gson.toJson(config, type, writer);
		}

		return true;
	}

	@DELETE
	@Path("/{name:[a-zA-Z0-9\\-]+\\.[a-zA-Z]{3}}")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	@Secured(UserType.ADMIN)
	public boolean deleteImageByName(@PathParam("name") String name)
			throws IOException
	{
		if (StringUtils.isEmpty(name))
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return false;
		}

		// Get the template images folder
		File parent = new File(PropertyWatcher.get(ServerProperty.DATA_DIRECTORY_EXTERNAL), "images");
		// Get the file within it
		File large = new File(new File(parent, ImageType.template.name()), name);

		// Check it's actually a child of the template images folder
		if (!FileUtils.isSubDirectory(parent, large))
		{
			resp.sendError(Response.Status.FORBIDDEN.getStatusCode());
			return false;
		}
		// Then check it exists
		if (!large.exists())
		{
			resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
			return false;
		}

		// Get the thumbnail
		File small = new File(large.getParentFile(), "thumbnail-" + large.getName());
		// Read the carousel.json file
		File configFile = ResourceUtils.getFromExternal(resp, "carousel.json", "template");
		CarouselConfig config;
		Gson gson = new Gson();
		Type type = new TypeToken<CarouselConfig>()
		{
		}.getType();

		try (Reader br = new InputStreamReader(new FileInputStream(configFile), StandardCharsets.UTF_8))
		{
			config = gson.fromJson(br, type);

			for (Map.Entry<String, List<CarouselConfig.ImageConfig>> entry : config.entrySet())
			{
				if (!CollectionUtils.isEmpty(entry.getValue()))
				{
					// Remove those entries that match based on the filename
					entry.setValue(entry.getValue().stream().filter(i -> !Objects.equals(i.getName(), large.getName())).collect(Collectors.toList()));
				}
			}
		}

		// Write the file back
		try (Writer writer = new OutputStreamWriter(new FileOutputStream(configFile), StandardCharsets.UTF_8))
		{
			gson.toJson(config, type, writer);
		}

		// Delete original and optionally the thumbnail
		large.delete();
		if (small.exists())
			small.delete();

		return true;
	}

	@DELETE
	@Path("/{imageId:\\d+}")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	@Secured({UserType.DATA_CURATOR})
	public boolean deleteImage(@PathParam("imageId") Integer imageId)
			throws IOException, SQLException
	{
		if (imageId == null)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return false;
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			ImagesRecord image = context.selectFrom(IMAGES)
										.where(IMAGES.ID.eq(imageId))
										.fetchAny();

			if (image == null)
			{
				resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
				return false;
			}

			File large = new File(new File(new File(PropertyWatcher.get(ServerProperty.DATA_DIRECTORY_EXTERNAL), "images"), ImageType.database.name()), image.getPath());
			File small = new File(large.getParentFile(), "thumbnail-" + large.getName());

			if (large.exists() && large.isFile())
				large.delete();
			if (small.exists() && small.isFile())
				small.delete();

			return image.delete() > 0;
		}
	}

	@GET
	@Path("/src/{name}")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces({"image/png", "image/jpeg", "image/svg+xml", "image/*"})
	public Response getImageNameDummy(@QueryParam("type") String imageType, @QueryParam("name") String name, @QueryParam("size") String size, @QueryParam("token") String token)
			throws IOException
	{
		return this.getImageLocal(imageType, name, size, token, true);
	}

	@GET
	@Path("/{imageId:\\d+}/src")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces({"image/png", "image/jpeg", "image/svg+xml", "image/*"})
	public Response getImageByID(@PathParam("imageId") Integer imageId, @QueryParam("type") String imageType, @QueryParam("name") String name, @QueryParam("size") String size, @QueryParam("token") String token)
			throws IOException, SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			ViewTableImages image = context.selectFrom(VIEW_TABLE_IMAGES)
										   .where(VIEW_TABLE_IMAGES.IMAGE_ID.eq(imageId))
										   .fetchAnyInto(ViewTableImages.class);

			if (image == null)
			{
				return Response.status(Response.Status.NOT_FOUND).build();
			}
			else
			{
				// Trait reference images are free to view so GridScore can get to them without a token
				boolean checkToken = !image.getImageRefTable().equals("phenotypes") || !image.getImageIsReference();
				return getImageLocal(imageType, image.getImagePath(), size, token, checkToken);
			}
		}
	}

	@GET
	@Path("/src")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces({"image/png", "image/jpeg", "image/svg+xml", "image/*"})
	public Response getImage(@QueryParam("type") String imageType, @QueryParam("name") String name, @QueryParam("size") String size, @QueryParam("token") String token)
			throws IOException
	{
		return getImageLocal(imageType, name, size, token, true);
	}

	private Response getImageLocal(String imageType, String name, String size, String token, boolean checkToken)
			throws IOException
	{
		AuthenticationMode mode = PropertyWatcher.get(ServerProperty.AUTHENTICATION_MODE, AuthenticationMode.class);

		ImageType type;
		try
		{
			type = ImageType.valueOf(imageType);
		}
		catch (Exception e)
		{
			type = null;
		}

		if (type == null)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return null;
		}

		// If it's not a template image, check the image token
		if (mode == AuthenticationMode.FULL && type != ImageType.template)
		{
			if (checkToken && (StringUtils.isEmpty(token) || !AuthenticationFilter.isValidImageToken(token)))
			{
				resp.sendError(Response.Status.FORBIDDEN.getStatusCode());
				return null;
			}
		}

		if (!StringUtils.isEmpty(name))
		{
			File parent = new File(PropertyWatcher.get(ServerProperty.DATA_DIRECTORY_EXTERNAL), "images");
			File large = new File(new File(parent, type.name()), name);

			if (!FileUtils.isSubDirectory(parent, large))
			{
				resp.sendError(Response.Status.FORBIDDEN.getStatusCode());
				return null;
			}

			File small = new File(large.getParentFile(), "thumbnail-" + large.getName());

			name = large.getName();
			String extension = name.substring(name.lastIndexOf(".") + 1).toLowerCase();

			String mediaType;

			switch (extension)
			{
				case "jpg":
				case "jpeg":
					mediaType = "image/jpeg";
					break;
				case "png":
					mediaType = "image/png";
					break;
				case "svg":
					mediaType = "image/svg+xml";
					break;
				default:
					mediaType = "image/*";
			}

			if (large.exists() && large.isFile())
			{
				if (!small.exists() && !Objects.equals(extension, "svg"))
				{
					try
					{
						Thumbnails.of(large)
								  .height(500)
								  .keepAspectRatio(true)
								  .toFile(small);
					}
					catch (IOException e)
					{
						e.printStackTrace();
					}
				}

				File file;

				// COUSIN: no thumbnail (a format the thumbnails cannot read, e.g. a WebP image named .png): the image itself
				// instead of an error
				if (StringUtils.isEmpty(size) || size.equals("large") || !small.exists())
					file = large;
				else
					file = small;

				// COUSIN: the type of the image by its content when its name says otherwise (e.g. WebP named .png)
				String sniffed = sniffMediaType(file);
				if (sniffed != null)
					mediaType = sniffed;

				try
				{
					byte[] bytes = IOUtils.toByteArray(file.toURI());

					// COUSIN: an SVG without its namespace (or viewBox) is not drawn as an image (<img>): both added
					if (Objects.equals(mediaType, "image/svg+xml"))
						bytes = completeSvg(bytes);

					Response.ResponseBuilder builder = Response.ok(new ByteArrayInputStream(bytes))
															   .header("Content-Type", mediaType);
					// COUSIN: an SVG opened on its own runs nothing
					if (Objects.equals(mediaType, "image/svg+xml"))
						builder.header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; sandbox");
					return builder.build();
				}
				catch (IOException e)
				{
					e.printStackTrace();

					resp.sendError(Response.Status.INTERNAL_SERVER_ERROR.getStatusCode());
					return null;
				}
			}
			else
			{
				resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
				return null;
			}
		}
		else
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return null;
		}
	}

	/**
	 * COUSIN: the root <svg> given the SVG namespace when it has none, and a viewBox (from its width and height) so it
	 * scales; anything else unchanged
	 */
	static byte[] completeSvg(byte[] bytes)
	{
		String content = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
		java.util.regex.Matcher root = java.util.regex.Pattern.compile("<svg\\b[^>]*>", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(content);
		if (!root.find())
			return bytes;

		String tag = root.group();
		String fixed = tag;
		if (!tag.contains("xmlns=") && !tag.contains("xmlns ="))
			fixed = fixed.replaceFirst("(?i)<svg", "<svg xmlns=\"http://www.w3.org/2000/svg\"");
		if (!tag.toLowerCase(Locale.ROOT).contains("viewbox"))
		{
			java.util.regex.Matcher width = java.util.regex.Pattern.compile("\\swidth\\s*=\\s*\"([0-9.]+)(px)?\"").matcher(tag);
			java.util.regex.Matcher height = java.util.regex.Pattern.compile("\\sheight\\s*=\\s*\"([0-9.]+)(px)?\"").matcher(tag);
			if (width.find() && height.find())
				fixed = fixed.replaceFirst("(?i)<svg", "<svg viewBox=\"0 0 " + width.group(1) + " " + height.group(1) + "\"");
		}

		if (Objects.equals(tag, fixed))
			return bytes;
		return (content.substring(0, root.start()) + fixed + content.substring(root.end())).getBytes(java.nio.charset.StandardCharsets.UTF_8);
	}

	/**
	 * COUSIN: the media type of an image by its first bytes (JPEG, PNG, GIF, WebP); null when not one of them (the type
	 * by the name of the file is kept).
	 */
	static String sniffMediaType(File file)
	{
		byte[] head = new byte[12];
		try (InputStream is = new FileInputStream(file))
		{
			int read = is.read(head);
			if (read < 12)
				return null;
		}
		catch (IOException e)
		{
			return null;
		}

		if ((head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8)
			return "image/jpeg";
		if ((head[0] & 0xFF) == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G')
			return "image/png";
		if (head[0] == 'G' && head[1] == 'I' && head[2] == 'F')
			return "image/gif";
		if (head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F' && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P')
			return "image/webp";
		return null;
	}

	public enum ImageType
	{
		climate,
		database,
		news,
		template,
		mapoverlay,
		storysteps,
		projects
	}
}
