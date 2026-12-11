package jhi.germinate.server.util;

import com.google.gson.*;
import jhi.germinate.resource.enums.ServerProperty;
import jhi.germinate.server.database.codegen.tables.records.*;
import jhi.germinate.server.database.pojo.Exif;
import org.jooq.DSLContext;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.ImageToTags.IMAGE_TO_TAGS;
import static jhi.germinate.server.database.codegen.tables.Images.IMAGES;
import static jhi.germinate.server.database.codegen.tables.Imagetags.IMAGETAGS;
import static jhi.germinate.server.database.codegen.tables.Imagetypes.IMAGETYPES;

/**
 * COUSIN: the images of Genesys accessions brought with their import (CousinGenesysImport, "Include images"): per image
 * of the gallery of the accession (GET /api/v2/acn/details/{uuid}, imageGallery.images, the public ones), its thumbnail
 * (THUMBNAIL, a public file of the Genesys repository) saved as an image of the germplasm, as the images uploaded for a
 * germplasm (images/database/upload, imagetype of germinatebase), with:
 * <ul>
 * <li>the description of Genesys (else its title, else the name of its file);</li>
 * <li>the tag TAG (made when missing);</li>
 * <li>the address of the original in Genesys (cousin_image_sources: the web app opens it instead of the thumbnail).</li>
 * </ul>
 * The thumbnails are downloaded before the transaction (temporary files), then moved to the images in it; the files of a
 * transaction that fails are deleted by the import.
 */
public class CousinGenesysImages
{
	public static final String SOURCE    = "genesys";
	public static final String TAG       = "Genesys";
	/** The size of the thumbnails of Genesys (200x200 and 300x300 exist) */
	private static final String THUMBNAIL = "300x300";

	private static final HttpClient CLIENT = HttpClient.newBuilder()
													  .followRedirects(HttpClient.Redirect.NORMAL)
													  .connectTimeout(Duration.ofSeconds(20))
													  .build();

	/** A thumbnail downloaded: its temporary file, the description, the identifier and the original in Genesys */
	public static class Downloaded
	{
		public final File   file;
		public final String description;
		public final String sourceId;
		public final String url;

		Downloaded(File file, String description, String sourceId, String url)
		{
			this.file = file;
			this.description = description;
			this.sourceId = sourceId;
			this.url = url;
		}
	}

	/**
	 * The thumbnails of the public images of an accession, downloaded to temporary files (deleteAll when done). An image
	 * whose thumbnail can't be had is left out.
	 */
	public static List<Downloaded> download(String accessionUuid, String token)
			throws CousinGenesysPassport.GenesysException
	{
		return download(accessionUuid, token, Collections.emptySet());
	}

	/** As download, without the images whose Genesys id is in skip (not downloaded) */
	public static List<Downloaded> download(String accessionUuid, String token, Set<String> skip)
			throws CousinGenesysPassport.GenesysException
	{
		JsonObject details = CousinGenesysPassport.fetchDetails(accessionUuid, token);
		List<Downloaded> result = new ArrayList<>();
		JsonElement gallery = details.get("imageGallery");
		if (gallery == null || !gallery.isJsonObject() || !gallery.getAsJsonObject().has("images") || !gallery.getAsJsonObject().get("images").isJsonArray())
			return result;

		for (JsonElement element : gallery.getAsJsonObject().getAsJsonArray("images"))
		{
			if (!element.isJsonObject())
				continue;
			JsonObject image = element.getAsJsonObject();
			if (image.has("public") && image.get("public").isJsonPrimitive() && !image.get("public").getAsBoolean())
				continue;
			if (skip.contains(text(image, "uuid")))
				continue;
			String thumbnailPath = text(image, "thumbnailPath");
			String storagePath = text(image, "storagePath");
			if (thumbnailPath == null || storagePath == null)
				continue;

			File file = null;
			try
			{
				file = File.createTempFile("genesys-", ".jpg");
				HttpResponse<Path> response = CLIENT.send(HttpRequest.newBuilder(URI.create(CousinGenesys.apiUrl() + "/repository/d/_thumbs" + encodePath(thumbnailPath) + "/" + THUMBNAIL + ".jpg"))
																	 .timeout(Duration.ofSeconds(60))
																	 .GET()
																	 .build(), HttpResponse.BodyHandlers.ofFile(file.toPath()));
				String type = response.headers().firstValue("Content-Type").orElse("");
				if (response.statusCode() != 200 || !type.startsWith("image/") || file.length() == 0)
				{
					Files.deleteIfExists(file.toPath());
					continue;
				}
				result.add(new Downloaded(file, description(image), text(image, "uuid"), CousinGenesys.apiUrl() + "/repository/d" + encodePath(storagePath)));
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
				deleteQuietly(file);
				deleteAll(result);
				throw new CousinGenesysPassport.GenesysException(504);
			}
			catch (Exception e)
			{
				deleteQuietly(file);
			}
		}
		return result;
	}

	/** The id of the image type of germplasm and of the tag TAG (made when missing) */
	public static int[] prepare(DSLContext tx)
	{
		Integer typeId = tx.select(IMAGETYPES.ID).from(IMAGETYPES).where(IMAGETYPES.REFERENCE_TABLE.eq("germinatebase")).orderBy(IMAGETYPES.ID).limit(1).fetchOne(IMAGETYPES.ID);
		if (typeId == null)
			throw new IllegalStateException("No image type of germplasm.");
		ImagetagsRecord tag = tx.selectFrom(IMAGETAGS).where(IMAGETAGS.TAG_NAME.eq(TAG)).fetchAny();
		if (tag == null)
		{
			tag = tx.newRecord(IMAGETAGS);
			tag.setTagName(TAG);
			tag.setCreatedOn(new Timestamp(System.currentTimeMillis()));
			tag.store();
		}
		return new int[]{typeId, tag.getId()};
	}

	/**
	 * The thumbnails of an accession made images of its germplasm (inside the transaction of the import). The files moved
	 * to the folder of the images are added to written (to delete them when the transaction fails).
	 */
	public static int save(DSLContext tx, int germplasmId, List<Downloaded> images, int[] typeAndTag, List<File> written)
			throws IOException
	{
		if (images == null || images.isEmpty())
			return 0;
		File folder = new File(new File(new File(PropertyWatcher.get(ServerProperty.DATA_DIRECTORY_EXTERNAL), "images"), "database"), "upload");
		folder.mkdirs();

		int count = 0;
		for (Downloaded image : images)
		{
			File target = new File(folder, UUID.randomUUID() + ".jpg");
			Files.copy(image.file.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
			written.add(target);

			ImagesRecord record = tx.newRecord(IMAGES);
			record.setImagetypeId(typeAndTag[0]);
			record.setForeignId(germplasmId);
			record.setPath("upload/" + target.getName());
			record.setDescription(image.description);
			// Not read again by the EXIF task (a thumbnail has none; the task would also clear the date)
			record.setExif(new Exif());
			record.setCreatedOn(new Timestamp(System.currentTimeMillis()));
			record.store();

			tx.insertInto(IMAGE_TO_TAGS, IMAGE_TO_TAGS.IMAGE_ID, IMAGE_TO_TAGS.IMAGETAG_ID).values(record.getId(), typeAndTag[1]).execute();
			tx.execute("INSERT INTO cousin_image_sources (image_id, source, source_id, url) VALUES (?, ?, ?, ?)", record.getId(), SOURCE, image.sourceId, image.url);
			count++;
		}
		return count;
	}

	/**
	 * The images of a Genesys accession added to a germplasm (passport edit, "Include images"), without those already
	 * brought from Genesys for it. The number added.
	 */
	public static int addToGermplasm(DSLContext context, int germplasmId, String accessionUuid, String token)
			throws CousinGenesysPassport.GenesysException, IOException
	{
		Set<String> existing = new HashSet<>(context.fetch("SELECT s.source_id FROM cousin_image_sources s JOIN images i ON i.id = s.image_id JOIN imagetypes t ON t.id = i.imagetype_id"
														  + " WHERE s.source = ? AND t.reference_table = germinatebase AND i.foreign_id = ?", SOURCE, germplasmId)
												.getValues(0, String.class));
		List<Downloaded> images = download(accessionUuid, token, existing);
		List<File> written = new ArrayList<>();
		boolean saved = false;
		try
		{
			int[] count = {0};
			context.transaction(configuration -> {
				DSLContext tx = org.jooq.impl.DSL.using(configuration);
				count[0] = images.isEmpty() ? 0 : save(tx, germplasmId, images, prepare(tx), written);
			});
			saved = true;
			return count[0];
		}
		finally
		{
			deleteAll(images);
			if (!saved)
				written.forEach(CousinGenesysImages::deleteQuietly);
		}
	}

	public static void deleteAll(Collection<Downloaded> images)
	{
		if (images != null)
			images.forEach(i -> deleteQuietly(i.file));
	}

	public static void deleteQuietly(File file)
	{
		try
		{
			if (file != null)
				Files.deleteIfExists(file.toPath());
		}
		catch (IOException e)
		{
			// Left for the cleanup of the system
		}
	}

	/** The description of Genesys, else its title, else the name of its file (the description of an image is required) */
	private static String description(JsonObject image)
	{
		for (String key : new String[]{"description", "title", "originalFilename"})
		{
			String value = text(image, key);
			if (value != null)
				return value;
		}
		return TAG;
	}

	/** A path of the repository with each part encoded (names may have spaces) */
	private static String encodePath(String path)
	{
		StringBuilder result = new StringBuilder();
		for (String part : path.split("/"))
		{
			if (part.isEmpty())
				continue;
			result.append('/').append(java.net.URLEncoder.encode(part, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20"));
		}
		return result.toString();
	}

	private static String text(JsonObject object, String key)
	{
		if (object == null || !object.has(key) || !object.get(key).isJsonPrimitive())
			return null;
		String value = object.get(key).getAsString().trim();
		return value.isEmpty() ? null : value;
	}
}
