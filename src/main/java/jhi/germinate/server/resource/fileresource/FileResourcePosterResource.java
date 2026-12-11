package jhi.germinate.server.resource.fileresource;

import jakarta.servlet.annotation.MultipartConfig;
import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.*;
import jhi.germinate.server.*;
import jhi.germinate.server.database.codegen.tables.records.FileresourcesRecord;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;
import org.glassfish.jersey.media.multipart.FormDataParam;
import org.jooq.*;
import org.jooq.impl.DSL;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.*;
import java.util.List;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Datasetfileresources.*;
import static jhi.germinate.server.database.codegen.tables.Fileresources.*;

/**
 * COUSIN: the posters of the videos of the Media page (a frame of the video as a JPEG, and its duration), so that the
 * page shows images instead of reading the videos. Made by the client (the frame drawn in the browser) when a video is
 * uploaded, or by a data curator visiting the Media page for the videos without one. Kept in
 * &lt;data directory&gt;/images/fileresource-poster as &lt;id&gt;.jpg and &lt;id&gt;.txt (the duration in seconds); deleted
 * with their data resource.
 */
@Path("fileresource")
@MultipartConfig
public class FileResourcePosterResource extends ContextResource
{
	private static final String FOLDER = "fileresource-poster";
	// The largest poster taken (bytes) and its largest width (pixels, larger ones scaled down)
	private static final long MAX_SIZE = 5 * 1024 * 1024;
	private static final int  MAX_WIDTH = 960;

	private static File getFolder()
	{
		return new File(new File(PropertyWatcher.get(ServerProperty.DATA_DIRECTORY_EXTERNAL), "images"), FOLDER);
	}

	private static File getPosterFile(int id)
	{
		return new File(getFolder(), id + ".jpg");
	}

	private static File getDurationFile(int id)
	{
		return new File(getFolder(), id + ".txt");
	}

	/** Deletes the poster of a data resource (if any) */
	public static void deletePoster(Integer id)
	{
		if (id == null)
			return;
		getPosterFile(id).delete();
		getDurationFile(id).delete();
	}

	/**
	 * The data resources with a poster: [{ fileresourceId, duration }] (duration in seconds, or null)
	 */
	@GET
	@Path("/poster")
	@Produces(MediaType.APPLICATION_JSON)
	public List<Map<String, Object>> getPosters()
	{
		List<Map<String, Object>> result = new ArrayList<>();
		File[] files = getFolder().listFiles((dir, name) -> name.matches("\\d+\\.jpg"));

		if (files == null)
			return result;

		for (File file : files)
		{
			int id = Integer.parseInt(file.getName().substring(0, file.getName().length() - 4));
			Map<String, Object> poster = new HashMap<>();
			poster.put("fileresourceId", id);
			poster.put("duration", readDuration(id));
			result.add(poster);
		}

		return result;
	}

	/**
	 * The poster of a data resource (as its download: the token in the URL; resources of a dataset only for those who
	 * may see the dataset)
	 */
	@GET
	@Path("/{fileResourceId:\\d+}/poster")
	@Produces("image/jpeg")
	public Response getPoster(@PathParam("fileResourceId") Integer fileResourceId, @QueryParam("token") String token)
		throws IOException, SQLException
	{
		AuthenticationFilter.UserDetails userDetails = StringUtils.isEmpty(token) ? null : AuthenticationFilter.getDetailsFromUrlToken(token);
		if (userDetails == null)
			userDetails = new AuthenticationFilter.UserDetails(-1000, token, token, UserType.UNKNOWN, AuthenticationFilter.AGE);

		File poster = getPosterFile(fileResourceId);
		if (!poster.exists() || getVisibleRecord(fileResourceId, userDetails) == null)
			return Response.status(Response.Status.NOT_FOUND).build();

		CacheControl cache = new CacheControl();
		cache.setMaxAge(3600);
		return Response.ok(poster)
					   .type("image/jpeg")
					   .cacheControl(cache)
					   .lastModified(new java.util.Date(poster.lastModified()))
					   .build();
	}

	/**
	 * A poster for a data resource (data curators): the image (JPEG or PNG, stored as JPEG, at most MAX_WIDTH wide) and the
	 * duration of the video in seconds (optional)
	 */
	@POST
	@Path("/{fileResourceId:\\d+}/poster")
	@Consumes(MediaType.MULTIPART_FORM_DATA)
	@Produces(MediaType.APPLICATION_JSON)
	@Secured({UserType.DATA_CURATOR})
	public boolean postPoster(@PathParam("fileResourceId") Integer fileResourceId, @FormDataParam("poster") InputStream posterIs, @FormDataParam("duration") String duration)
		throws IOException, SQLException
	{
		if (fileResourceId == null || posterIs == null)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return false;
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			if (context.fetchExists(FILERESOURCES, FILERESOURCES.ID.eq(fileResourceId)) == false)
			{
				resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
				return false;
			}
		}

		byte[] bytes = posterIs.readNBytes((int) MAX_SIZE + 1);
		if (bytes.length > MAX_SIZE)
		{
			resp.sendError(Response.Status.REQUEST_ENTITY_TOO_LARGE.getStatusCode());
			return false;
		}

		BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
		if (image == null)
		{
			resp.sendError(Response.Status.UNSUPPORTED_MEDIA_TYPE.getStatusCode());
			return false;
		}

		// As JPEG (no transparency), at most MAX_WIDTH wide
		int width = Math.min(MAX_WIDTH, image.getWidth());
		int height = Math.max(1, Math.round(image.getHeight() * (width / (float) image.getWidth())));
		BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = out.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.setColor(java.awt.Color.BLACK);
		g.fillRect(0, 0, width, height);
		g.drawImage(image, 0, 0, width, height, null);
		g.dispose();

		getFolder().mkdirs();
		ImageIO.write(out, "jpg", getPosterFile(fileResourceId));

		Double seconds = null;
		try
		{
			if (!StringUtils.isEmpty(duration))
				seconds = Double.parseDouble(duration);
		}
		catch (NumberFormatException e)
		{
			// No duration
		}

		File durationFile = getDurationFile(fileResourceId);
		if (seconds != null && seconds > 0 && !seconds.isInfinite() && !seconds.isNaN())
			Files.write(durationFile.toPath(), Double.toString(seconds).getBytes(StandardCharsets.UTF_8));
		else
			durationFile.delete();

		return true;
	}

	private static Double readDuration(int id)
	{
		File file = getDurationFile(id);
		if (!file.exists())
			return null;
		try
		{
			return Double.parseDouble(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).trim());
		}
		catch (IOException | NumberFormatException e)
		{
			return null;
		}
	}

	// The record when this user may see it (no dataset, or a dataset of the user)
	private FileresourcesRecord getVisibleRecord(Integer fileResourceId, AuthenticationFilter.UserDetails userDetails)
		throws SQLException
	{
		List<Integer> datasetIds = AuthorizationFilter.getDatasetIds(req, userDetails, null, true);

		try (Connection conn = Database.getConnection())
		{
			Condition cond = DSL.notExists(DSL.selectOne().from(DATASETFILERESOURCES).where(DATASETFILERESOURCES.FILERESOURCE_ID.eq(FILERESOURCES.ID)))
								.or(DSL.exists(DSL.selectOne().from(DATASETFILERESOURCES).where(DATASETFILERESOURCES.FILERESOURCE_ID.eq(FILERESOURCES.ID).and(DATASETFILERESOURCES.DATASET_ID.in(datasetIds)))))
								// COUSIN: and its state (public, private, hidden) lets the user see it
								.and(CousinFileresources.visible(FILERESOURCES.ID, userDetails));
			return Database.getContext(conn).selectFrom(FILERESOURCES)
						   .where(FILERESOURCES.ID.eq(fileResourceId).and(cond))
						   .fetchAny();
		}
	}
}
