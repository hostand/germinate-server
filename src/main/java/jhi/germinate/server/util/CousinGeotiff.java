package jhi.germinate.server.util;

import com.google.gson.Gson;
import jhi.germinate.server.database.codegen.enums.MapoverlaysReferenceTable;
import jhi.germinate.server.database.codegen.routines.DatasetMeta;
import jhi.germinate.server.database.codegen.tables.records.MapoverlaysRecord;
import jhi.germinate.server.resource.ResourceUtils;
import jhi.germinate.server.resource.images.ImageResource;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import javax.imageio.*;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;

import static jhi.germinate.server.database.codegen.tables.Climatedata.CLIMATEDATA;
import static jhi.germinate.server.database.codegen.tables.Climates.CLIMATES;
import static jhi.germinate.server.database.codegen.tables.Datasets.DATASETS;
import static jhi.germinate.server.database.codegen.tables.Mapoverlays.MAPOVERLAYS;
import static jhi.germinate.server.database.codegen.tables.Phenotypedata.PHENOTYPEDATA;
import static jhi.germinate.server.database.codegen.tables.Phenotypes.PHENOTYPES;
import static jhi.germinate.server.database.codegen.tables.Trialsetup.TRIALSETUP;

/**
 * COUSIN: the GeoTIFFs of the data upload page. Each file is sent by itself and converted in the background by the GDAL
 * service ({@link CousinGdal}) to the image shown on the maps, kept in a folder of its own in "async" (deleted with the
 * old ones by AsyncFolderCleanupTask when never used). Storing them: one row of mapoverlays each, in one transaction, for
 * the climate or the trials dataset chosen, linked to one of its variables when one was given (then a data point of the
 * dataset, see the procedure dataset_meta).
 */
public class CousinGeotiff
{
	public static final int TYPE_TRIALS  = 3;
	public static final int TYPE_CLIMATE = 5;

	private static final String TIF      = "image.tif";
	private static final String PNG      = "image.png";
	private static final String STATE    = "geotiff.json";
	private static final int    PREVIEW  = 180;

	/** The outcome of store when an image has the name of another one of its dataset */
	public static final String NAME_EXISTS = "nameExists";

	private static final Set<String>     ACTIVE    = ConcurrentHashMap.newKeySet();
	private static final ExecutorService CONVERTER = Executors.newFixedThreadPool(2, r -> {
		Thread t = new Thread(r, "cousin-geotiff");
		t.setDaemon(true);
		return t;
	});

	/** What is known of a file sent: converting, ready (its corners) or failed (the reason) */
	public static class State
	{
		public Integer userId;
		public String  name;
		public String  status;
		public String  reason;
		public double[] bounds;
	}

	/** An image to store: its uploaded file, climate or trial, one of the variables of the dataset (or none), its day */
	public static class Image
	{
		public String  uuid;
		public String  type;
		public Integer variableId;
		public String  date;
		public String  description;
	}

	public static class Request
	{
		public Integer     climateDatasetId;
		public Integer     trialDatasetId;
		public List<Image> images;
	}

	private static File folder(String uuid)
			throws IOException
	{
		if (uuid == null || !uuid.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))
			return null;
		return ResourceUtils.getFromExternal(null, uuid, "async");
	}

	private static void write(File folder, State state)
			throws IOException
	{
		// Never read half written
		File part = new File(folder, STATE + ".part");
		Files.writeString(part.toPath(), new Gson().toJson(state), StandardCharsets.UTF_8);
		Files.move(part.toPath(), new File(folder, STATE).toPath(), StandardCopyOption.REPLACE_EXISTING);
	}

	/** The state of a file sent by this user, null when there is none */
	public static State state(String uuid, Integer userId)
			throws IOException
	{
		File folder = folder(uuid);
		File file = folder == null ? null : new File(folder, STATE);
		if (file == null || !file.isFile())
			return null;

		// Before reading: a conversion ending now is read as ended
		boolean active = ACTIVE.contains(uuid);
		State state = new Gson().fromJson(Files.readString(file.toPath(), StandardCharsets.UTF_8), State.class);
		if (state == null || !Objects.equals(state.userId, userId))
			return null;
		if ("converting".equals(state.status) && !active)
		{
			// The server was restarted meanwhile
			state.status = "failed";
			state.reason = "error";
		}
		return state;
	}

	/** The file names of the images of a dataset, in lower case: a name is there once */
	public static Set<String> names(DSLContext context, Integer datasetId)
	{
		Set<String> result = new TreeSet<>();
		context.select(MAPOVERLAYS.NAME).from(MAPOVERLAYS).where(MAPOVERLAYS.DATASET_ID.eq(datasetId)).forEach(r -> result.add(r.value1().trim().toLowerCase(Locale.ROOT)));
		return result;
	}

	/** Keeps a file sent and starts its conversion: its id */
	public static String receive(InputStream input, String name, Integer userId)
			throws IOException
	{
		String uuid = UUID.randomUUID().toString();
		File folder = folder(uuid);
		folder.mkdirs();
		File tif = new File(folder, TIF);

		State state = new State();
		state.userId = userId;
		state.name = name;
		state.status = "converting";

		try
		{
			Files.copy(input, tif.toPath());
			if (!isTiff(tif))
			{
				state.status = "failed";
				state.reason = "unreadable";
			}
			else if (CousinGdal.isTooLarge(tif.length()))
			{
				state.status = "failed";
				state.reason = "tooLarge";
			}
			write(folder, state);
		}
		catch (IOException e)
		{
			// The upload was cut (cancelled)
			org.apache.commons.io.FileUtils.deleteQuietly(folder);
			throw e;
		}

		if ("converting".equals(state.status))
		{
			ACTIVE.add(uuid);
			CONVERTER.submit(() -> convert(uuid, folder, state));
		}
		else
		{
			Files.deleteIfExists(tif.toPath());
		}
		return uuid;
	}

	private static boolean isTiff(File file)
			throws IOException
	{
		byte[] b;
		try (InputStream is = new FileInputStream(file))
		{
			b = is.readNBytes(4);
		}
		// Little or big endian, classic (42) or BigTIFF (43)
		return b.length == 4 && ((b[0] == 'I' && b[1] == 'I' && (b[2] == 42 || b[2] == 43) && b[3] == 0)
				|| (b[0] == 'M' && b[1] == 'M' && b[2] == 0 && (b[3] == 42 || b[3] == 43)));
	}

	private static void convert(String uuid, File folder, State state)
	{
		File tif = new File(folder, TIF);
		try
		{
			// Removed while it waited
			if (!tif.isFile())
				return;

			CousinGdal.Conversion result = CousinGdal.convert(tif, new File(folder, PNG));
			state.status = result.bounds == null ? "failed" : "ready";
			state.reason = result.reason;
			state.bounds = result.bounds;
			Files.deleteIfExists(tif.toPath());
			if (folder.isDirectory())
				write(folder, state);
		}
		catch (Exception e)
		{
			// The folder deleted meanwhile (the image taken off the list) or an error: read as failed
			if (folder.isDirectory())
				e.printStackTrace();
		}
		finally
		{
			ACTIVE.remove(uuid);
		}
	}

	/** The image of a file sent, small (PNG, at most 180 pixels a side) */
	public static byte[] preview(String uuid)
			throws IOException
	{
		File png = new File(folder(uuid), PNG);
		try (ImageInputStream input = ImageIO.createImageInputStream(png))
		{
			ImageReader reader = ImageIO.getImageReadersByFormatName("png").next();
			try
			{
				reader.setInput(input, true, true);
				int step = Math.max(1, (int) Math.ceil(Math.max(reader.getWidth(0), reader.getHeight(0)) / (double) PREVIEW));
				ImageReadParam param = reader.getDefaultReadParam();
				param.setSourceSubsampling(step, step, 0, 0);
				BufferedImage image = reader.read(0, param);
				ByteArrayOutputStream out = new ByteArrayOutputStream();
				ImageIO.write(image, "png", out);
				return out.toByteArray();
			}
			finally
			{
				reader.dispose();
			}
		}
	}

	public static void delete(String uuid)
			throws IOException
	{
		org.apache.commons.io.FileUtils.deleteQuietly(folder(uuid));
	}

	/** The variables with data in a dataset: its climates or its traits (id, name), by name */
	public static List<Map<String, Object>> variables(DSLContext context, Integer datasetId, int datasettypeId)
	{
		List<Map<String, Object>> result = new ArrayList<>();
		org.jooq.Select<? extends org.jooq.Record2<Integer, String>> select = datasettypeId == TYPE_CLIMATE
				? context.select(CLIMATES.ID, CLIMATES.NAME).from(CLIMATES)
						 .where(CLIMATES.ID.in(DSL.selectDistinct(CLIMATEDATA.CLIMATE_ID).from(CLIMATEDATA).where(CLIMATEDATA.DATASET_ID.eq(datasetId))))
						 .orderBy(CLIMATES.NAME)
				: context.select(PHENOTYPES.ID, PHENOTYPES.NAME).from(PHENOTYPES)
						 .where(PHENOTYPES.ID.in(DSL.selectDistinct(PHENOTYPEDATA.PHENOTYPE_ID).from(PHENOTYPEDATA)
													.join(TRIALSETUP).on(TRIALSETUP.ID.eq(PHENOTYPEDATA.TRIALSETUP_ID))
													.where(TRIALSETUP.DATASET_ID.eq(datasetId))))
						 .orderBy(PHENOTYPES.NAME);
		select.forEach(r -> {
			Map<String, Object> v = new LinkedHashMap<>();
			v.put("id", r.value1());
			v.put("name", r.value2());
			result.add(v);
		});
		return result;
	}

	public static File imageFolder()
	{
		return new File(new File(PropertyWatcher.get(jhi.germinate.resource.enums.ServerProperty.DATA_DIRECTORY_EXTERNAL), "images"), ImageResource.ImageType.mapoverlay.name());
	}

	/** The file of a map overlay: its id; those of before: their name */
	public static File imageFile(Integer id, String name)
	{
		File file = new File(imageFolder(), id + ".png");
		return file.isFile() || StringUtils.isEmpty(name) ? file : new File(imageFolder(), new File(name).getName());
	}

	/** Deletes the files of map overlays (by their ids) */
	public static void deleteFiles(Collection<Integer> ids)
	{
		for (Integer id : ids)
			new File(imageFolder(), id + ".png").delete();
	}

	/**
	 * Stores the images: all of them or none. The problem when something given is wrong, else null.
	 */
	public static String store(DSLContext context, Request request, Integer userId, boolean admin)
			throws IOException
	{
		if (request == null || request.images == null || request.images.isEmpty())
			return "No image given.";

		Map<Integer, Integer> datasets = new HashMap<>();
		Map<Integer, Set<Object>> variables = new HashMap<>();
		Map<String, MapoverlaysRecord> records = new HashMap<>();
		Map<Integer, Set<String>> names = new HashMap<>();
		Set<String> uuids = new HashSet<>();
		Timestamp now = new Timestamp(System.currentTimeMillis());

		for (Image image : request.images)
		{
			State state = image == null ? null : state(image.uuid, userId);
			if (state == null || !"ready".equals(state.status) || !uuids.add(image.uuid))
				return "An image is missing: send it again.";

			int type;
			if ("climate".equals(image.type))
				type = TYPE_CLIMATE;
			else if ("trial".equals(image.type))
				type = TYPE_TRIALS;
			else
				return state.name + ": no type given.";

			if (!datasets.containsKey(type))
			{
				Integer id = type == TYPE_CLIMATE ? request.climateDatasetId : request.trialDatasetId;
				if (id == null || !context.fetchExists(DATASETS, DATASETS.ID.eq(id).and(CousinDatasetUpload.appendable(type, userId, admin))))
					return "The dataset was not found or is not one you can add to.";
				datasets.put(type, id);
			}

			if (!names.computeIfAbsent(type, t -> names(context, datasets.get(t))).add(state.name.trim().toLowerCase(Locale.ROOT)))
				return NAME_EXISTS;

			if (image.variableId != null)
			{
				Set<Object> known = variables.computeIfAbsent(type, t -> {
					Set<Object> ids = new HashSet<>();
					variables(context, datasets.get(t), t).forEach(v -> ids.add(v.get("id")));
					return ids;
				});
				if (!known.contains(image.variableId))
					return state.name + ": the variable is not one of the dataset.";
			}

			LocalDate date;
			try
			{
				date = LocalDate.parse(image.date);
			}
			catch (Exception e)
			{
				return state.name + ": no date given.";
			}

			MapoverlaysRecord record = context.newRecord(MAPOVERLAYS);
			record.setName(state.name.trim());
			record.setDescription(StringUtils.isEmpty(image.description) ? null : image.description.trim());
			record.setBottomLeftLat(BigDecimal.valueOf(state.bounds[0]));
			record.setBottomLeftLng(BigDecimal.valueOf(state.bounds[1]));
			record.setTopRightLat(BigDecimal.valueOf(state.bounds[2]));
			record.setTopRightLng(BigDecimal.valueOf(state.bounds[3]));
			record.setIsLegend(false);
			record.setDatasetId(datasets.get(type));
			if (image.variableId != null)
			{
				record.setReferenceTable(type == TYPE_CLIMATE ? MapoverlaysReferenceTable.climates : MapoverlaysReferenceTable.phenotypes);
				record.setForeignId(image.variableId);
			}
			record.setRecordingDate(Timestamp.valueOf(date.atStartOfDay()));
			record.setCreatedOn(now);
			record.setUpdatedOn(now);
			records.put(image.uuid, record);
		}

		imageFolder().mkdirs();
		List<Integer> written = new ArrayList<>();
		try
		{
			context.transaction(configuration -> {
				for (Image image : request.images)
				{
					MapoverlaysRecord record = records.get(image.uuid);
					record.attach(configuration);
					record.store();
					// Its file: the id of the row (imageFile)
					written.add(record.getId());
					Files.copy(new File(folder(image.uuid), PNG).toPath(), new File(imageFolder(), record.getId() + ".png").toPath(), StandardCopyOption.REPLACE_EXISTING);
				}
			});
		}
		catch (RuntimeException e)
		{
			deleteFiles(written);
			throw e;
		}

		for (String uuid : uuids)
			delete(uuid);

		// Stored already: a problem with the counts must not read as a failed upload
		try
		{
			new DatasetMeta().execute(context.configuration());
		}
		catch (RuntimeException e)
		{
			e.printStackTrace();
		}
		return null;
	}
}
