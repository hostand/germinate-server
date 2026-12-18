package jhi.germinate.server.util;

import jhi.germinate.server.database.codegen.tables.records.*;
import jhi.germinate.resource.enums.ServerProperty;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import java.io.*;
import java.math.BigDecimal;
import java.nio.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.sql.Timestamp;
import java.util.*;
import java.util.zip.*;

import static jhi.germinate.server.database.codegen.tables.Datasetfileresources.DATASETFILERESOURCES;
import static jhi.germinate.server.database.codegen.tables.Fileresources.FILERESOURCES;
import static jhi.germinate.server.database.codegen.tables.Fileresourcetypes.FILERESOURCETYPES;
import static jhi.germinate.server.database.codegen.tables.Germinatebase.GERMINATEBASE;
import static jhi.germinate.server.database.codegen.tables.Trialsetup.TRIALSETUP;

/**
 * COUSIN: the shapefiles (the plots of a trial as polygons, zipped) of the trials datasets. Each polygon has the fields
 * row, column and germplasm (any case) of a plot of the dataset; those without germplasm (paths, borders) are left out.
 * The zip is read in place (nothing extracted) and kept as a data resource of the type "Trials Shapefile" linked to its
 * dataset: one per dataset, a new one takes the place of the former.
 */
public class CousinShapefile
{
	public static final String TYPE_NAME        = "Trials Shapefile";
	// The one the importer and FileResourceTypeResource look for
	public static final String TYPE_DESCRIPTION = "Shape file associated with a phenotypic trial. Fields within the shape file have to match the database entries.";
	/** The number of shapefiles of a dataset (its id: {0}) */
	public static final String COUNT_SQL        = "(SELECT COUNT(1) FROM `datasetfileresources` ms JOIN `fileresources` mf ON mf.`id` = ms.`fileresource_id` JOIN `fileresourcetypes` mt ON mt.`id` = mf.`fileresourcetype_id` WHERE ms.`dataset_id` = {0} AND mt.`name` = '" + TYPE_NAME + "')";

	/** The largest zip taken, the largest file read in it */
	public static final  long MAX_SIZE  = 50L * 1024 * 1024;
	private static final int  MAX_ENTRY = 200 * 1024 * 1024;
	private static final int  EXAMPLES  = 5;

	/** Why a shapefile can't be used; examples: some of the polygons (row | column | germplasm) or the fields */
	public static class Problem
	{
		public String       code;
		public int          count;
		public List<String> examples = new ArrayList<>();

		private Problem(String code)
		{
			this.code = code;
		}

		private void add(String example)
		{
			count++;
			if (examples.size() < EXAMPLES)
				examples.add(example);
		}
	}

	/** shapes: the polygons with germplasm; plots: those of the dataset with a row and a column */
	public static class Check
	{
		public int           shapes;
		public int           plots;
		public List<Problem> problems = new ArrayList<>();
	}

	private static class Content
	{
		private String                    problem;
		private final List<String>        missing = new ArrayList<>();
		private final List<String[]>      records = new ArrayList<>();
	}

	// The fields needed, the order of the values of a record
	private static final List<String> FIELDS = List.of("row", "column", "germplasm");

	private static byte[] read(ZipFile zip, ZipEntry entry, int limit)
			throws IOException
	{
		try (InputStream is = zip.getInputStream(entry))
		{
			return is.readNBytes(limit);
		}
	}

	private static ZipEntry entry(Map<String, ZipEntry> entries, String base, String extension)
	{
		return entries.get((base + "." + extension).toLowerCase(Locale.ROOT));
	}

	private static Charset charset(String name)
	{
		for (String candidate : new String[]{name, "windows-" + name})
		{
			try
			{
				return Charset.forName(candidate);
			}
			catch (IllegalArgumentException e)
			{
				// Not a name Java knows
			}
		}
		return StandardCharsets.UTF_8;
	}

	private static Content read(File file)
	{
		Content content = new Content();
		try (ZipFile zip = new ZipFile(file))
		{
			Map<String, ZipEntry> entries = new HashMap<>();
			List<String> bases = new ArrayList<>();
			for (Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); )
			{
				ZipEntry entry = e.nextElement();
				String name = entry.getName();
				if (entry.isDirectory() || name.contains("__MACOSX"))
					continue;
				entries.put(name.toLowerCase(Locale.ROOT), entry);
				if (name.toLowerCase(Locale.ROOT).endsWith(".shp"))
					bases.add(name.substring(0, name.length() - 4));
			}
			if (bases.size() != 1)
			{
				content.problem = bases.isEmpty() ? "noShp" : "severalShp";
				return content;
			}
			String base = bases.get(0);
			ZipEntry dbf = entry(entries, base, "dbf");
			if (dbf == null)
			{
				content.problem = "noDbf";
				return content;
			}

			// The header of the .shp: the type of the shapes (polygons), the corners of all of them
			byte[] header = read(zip, entry(entries, base, "shp"), 100);
			if (header.length < 100)
			{
				content.problem = "unreadable";
				return content;
			}
			ByteBuffer shp = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
			if (!Set.of(5, 15, 25).contains(shp.getInt(32)))
			{
				content.problem = "noPolygons";
				return content;
			}
			// Without a projection: only degrees can be placed on the map
			if (entry(entries, base, "prj") == null && (Math.abs(shp.getDouble(36)) > 180 || Math.abs(shp.getDouble(52)) > 180 || Math.abs(shp.getDouble(44)) > 90 || Math.abs(shp.getDouble(60)) > 90))
			{
				content.problem = "noProjection";
				return content;
			}

			ZipEntry cpg = entry(entries, base, "cpg");
			Charset charset = cpg == null ? StandardCharsets.UTF_8 : charset(new String(read(zip, cpg, 100), StandardCharsets.US_ASCII).trim());
			readDbf(read(zip, dbf, MAX_ENTRY), charset, content);
		}
		catch (IOException | RuntimeException e)
		{
			// Not a zip, or a damaged file
			content.problem = "unreadable";
		}
		return content;
	}

	private static void readDbf(byte[] data, Charset charset, Content content)
	{
		ByteBuffer dbf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
		int count = dbf.getInt(4);
		int headerLength = dbf.getShort(8) & 0xFFFF;
		int recordLength = dbf.getShort(10) & 0xFFFF;

		int[] offsets = {-1, -1, -1};
		int[] lengths = new int[3];
		int offset = 1;
		for (int i = 32; i + 32 <= headerLength && data[i] != 0x0D; i += 32)
		{
			int end = i;
			while (end < i + 11 && data[end] != 0)
				end++;
			int length = data[i + 16] & 0xFF;
			int field = FIELDS.indexOf(new String(data, i, end - i, charset).trim().toLowerCase(Locale.ROOT));
			if (field >= 0 && offsets[field] < 0)
			{
				offsets[field] = offset;
				lengths[field] = length;
			}
			offset += length;
		}
		for (int f = 0; f < FIELDS.size(); f++)
		{
			if (offsets[f] < 0)
				content.missing.add(FIELDS.get(f));
		}
		if (!content.missing.isEmpty())
		{
			content.problem = "missingFields";
			return;
		}

		for (int r = 0; r < count; r++)
		{
			int start = headerLength + r * recordLength;
			// Deleted
			if (data[start] == '*')
				continue;
			String[] values = new String[FIELDS.size()];
			for (int f = 0; f < values.length; f++)
				values[f] = new String(data, start + offsets[f], lengths[f], charset).replace("\0", "").trim();
			if (!values[2].isEmpty())
				content.records.add(values);
		}
		if (content.records.isEmpty())
			content.problem = "noPlots";
	}

	private static Integer number(String value)
	{
		try
		{
			return new BigDecimal(value).intValueExact();
		}
		catch (NumberFormatException | ArithmeticException e)
		{
			return null;
		}
	}

	private static String key(Object row, Object column, String germplasm)
	{
		return row + "|" + column + "|" + germplasm.trim().toLowerCase(Locale.ROOT);
	}

	/** The polygons of a zip against the plots of the dataset */
	public static Check check(DSLContext context, Integer datasetId, File file)
	{
		Check result = new Check();
		Set<String> known = new HashSet<>();
		context.select(TRIALSETUP.TRIAL_ROW, TRIALSETUP.TRIAL_COLUMN, GERMINATEBASE.NAME, GERMINATEBASE.DISPLAY_NAME)
			   .from(TRIALSETUP)
			   .join(GERMINATEBASE).on(GERMINATEBASE.ID.eq(TRIALSETUP.GERMINATEBASE_ID))
			   .where(TRIALSETUP.DATASET_ID.eq(datasetId).and(TRIALSETUP.TRIAL_ROW.isNotNull()).and(TRIALSETUP.TRIAL_COLUMN.isNotNull()))
			   .forEach(r -> {
				   result.plots++;
				   for (String name : new String[]{r.get(GERMINATEBASE.NAME), r.get(GERMINATEBASE.DISPLAY_NAME)})
				   {
					   if (!StringUtils.isEmpty(name))
						   known.add(key(r.get(TRIALSETUP.TRIAL_ROW), r.get(TRIALSETUP.TRIAL_COLUMN), name));
				   }
			   });

		Content content = read(file);
		if (content.problem != null)
		{
			Problem problem = new Problem(content.problem);
			content.missing.forEach(problem::add);
			result.problems.add(problem);
			return result;
		}

		result.shapes = content.records.size();
		Problem invalid = new Problem("invalidNumbers");
		Problem repeated = new Problem("duplicates");
		Problem unknown = new Problem("notInTrial");
		Set<String> found = new HashSet<>();
		for (String[] record : content.records)
		{
			String text = String.join(" | ", record);
			Integer row = number(record[0]);
			Integer column = number(record[1]);
			if (row == null || column == null)
			{
				invalid.add(text);
				continue;
			}
			String key = key(row, column, record[2]);
			if (!found.add(key))
				repeated.add(text);
			else if (!known.contains(key))
				unknown.add(text);
		}
		for (Problem problem : new Problem[]{invalid, repeated, unknown})
		{
			if (problem.count > 0)
				result.problems.add(problem);
		}
		return result;
	}

	/** The shapefiles of a dataset: the latest first */
	public static List<FileresourcesRecord> of(DSLContext context, Integer datasetId)
	{
		return context.select(FILERESOURCES.fields())
					  .from(FILERESOURCES)
					  .join(DATASETFILERESOURCES).on(DATASETFILERESOURCES.FILERESOURCE_ID.eq(FILERESOURCES.ID))
					  .join(FILERESOURCETYPES).on(FILERESOURCETYPES.ID.eq(FILERESOURCES.FILERESOURCETYPE_ID))
					  .where(DATASETFILERESOURCES.DATASET_ID.eq(datasetId).and(FILERESOURCETYPES.NAME.eq(TYPE_NAME)))
					  .orderBy(FILERESOURCES.ID.desc())
					  .fetchInto(FILERESOURCES);
	}

	private static File file(Integer typeId, String path)
	{
		return new File(folder(typeId), new File(path).getName());
	}

	private static File folder(Integer typeId)
	{
		return new File(new File(new File(PropertyWatcher.get(ServerProperty.DATA_DIRECTORY_EXTERNAL), "data"), "download"), Integer.toString(typeId));
	}

	/** The number of plots of a stored shapefile; null: its file is not there or can't be read */
	public static Integer plots(FileresourcesRecord shapefile)
	{
		File file = file(shapefile.getFileresourcetypeId(), shapefile.getPath());
		Content content = file.isFile() ? read(file) : null;
		return content == null || content.problem != null ? null : content.records.size();
	}

	/** Taken off the dataset; deleted when no other dataset has it: its file, to delete once the transaction is done */
	private static File remove(DSLContext context, Integer datasetId, FileresourcesRecord shapefile)
	{
		context.deleteFrom(DATASETFILERESOURCES)
			   .where(DATASETFILERESOURCES.DATASET_ID.eq(datasetId).and(DATASETFILERESOURCES.FILERESOURCE_ID.eq(shapefile.getId())))
			   .execute();
		if (context.fetchExists(DATASETFILERESOURCES, DATASETFILERESOURCES.FILERESOURCE_ID.eq(shapefile.getId())))
			return null;
		context.deleteFrom(FILERESOURCES).where(FILERESOURCES.ID.eq(shapefile.getId())).execute();
		return StringUtils.isEmpty(shapefile.getPath()) ? null : file(shapefile.getFileresourcetypeId(), shapefile.getPath());
	}

	/** False: not a shapefile of the dataset */
	public static boolean delete(DSLContext context, Integer datasetId, Integer id)
	{
		FileresourcesRecord shapefile = of(context, datasetId).stream().filter(s -> s.getId().equals(id)).findAny().orElse(null);
		if (shapefile == null)
			return false;
		File file = context.transactionResult(configuration -> remove(DSL.using(configuration), datasetId, shapefile));
		if (file != null)
			file.delete();
		return true;
	}

	/** Stores a checked zip in the place of the former ones of the dataset */
	public static void store(DSLContext context, Integer datasetId, File source, String name, Integer userId)
	{
		Timestamp now = new Timestamp(System.currentTimeMillis());
		List<File> former = new ArrayList<>();
		File[] target = {null};
		try
		{
			context.transaction(configuration -> {
				DSLContext tx = DSL.using(configuration);
				Integer typeId = tx.select(FILERESOURCETYPES.ID).from(FILERESOURCETYPES).where(FILERESOURCETYPES.NAME.eq(TYPE_NAME)).orderBy(FILERESOURCETYPES.ID).limit(1).fetchOne(FILERESOURCETYPES.ID);
				if (typeId == null)
				{
					FileresourcetypesRecord type = tx.newRecord(FILERESOURCETYPES);
					type.setName(TYPE_NAME);
					type.setDescription(TYPE_DESCRIPTION);
					type.setCreatedOn(now);
					type.store();
					typeId = type.getId();
				}

				for (FileresourcesRecord shapefile : of(tx, datasetId))
				{
					File file = remove(tx, datasetId, shapefile);
					if (file != null)
						former.add(file);
				}

				FileresourcesRecord record = tx.newRecord(FILERESOURCES);
				record.setName(name);
				record.setFilesize(source.length());
				record.setFileresourcetypeId(typeId);
				record.setCreatedOn(now);
				record.setUpdatedOn(now);
				record.store();
				// Named after its row: the name given is only shown
				record.setPath(record.getId() + "-plots.zip");
				record.store();
				tx.update(FILERESOURCES).set(CousinFileresources.CREATED_BY, userId).where(FILERESOURCES.ID.eq(record.getId())).execute();

				DatasetfileresourcesRecord link = tx.newRecord(DATASETFILERESOURCES);
				link.setDatasetId(datasetId);
				link.setFileresourceId(record.getId());
				link.setCreatedOn(now);
				link.setUpdatedOn(now);
				link.store();
				// The state of its dataset, before anybody can read it
				CousinFileresources.syncWithDatasets(tx);

				folder(typeId).mkdirs();
				target[0] = file(typeId, record.getPath());
				Files.copy(source.toPath(), target[0].toPath(), StandardCopyOption.REPLACE_EXISTING);
			});
		}
		catch (RuntimeException e)
		{
			if (target[0] != null)
				target[0].delete();
			throw e;
		}
		former.forEach(File::delete);
	}
}
