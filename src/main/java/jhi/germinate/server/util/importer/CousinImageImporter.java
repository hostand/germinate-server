package jhi.germinate.server.util.importer;

import jhi.germinate.server.Database;
import jhi.germinate.server.database.codegen.tables.records.*;
import jhi.germinate.server.database.pojo.ImportStatus;
import jhi.germinate.server.util.*;
import org.dhatim.fastexcel.reader.*;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import java.io.*;
import java.nio.file.*;
import java.nio.file.FileSystem;
import java.sql.*;
import java.text.*;
import java.util.Date;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Climates.CLIMATES;
import static jhi.germinate.server.database.codegen.tables.Fileresources.FILERESOURCES;
import static jhi.germinate.server.database.codegen.tables.Fileresourcetypes.FILERESOURCETYPES;
import static jhi.germinate.server.database.codegen.tables.Germinatebase.GERMINATEBASE;
import static jhi.germinate.server.database.codegen.tables.Groups.GROUPS;
import static jhi.germinate.server.database.codegen.tables.ImageToTags.IMAGE_TO_TAGS;
import static jhi.germinate.server.database.codegen.tables.Images.IMAGES;
import static jhi.germinate.server.database.codegen.tables.Imagetags.IMAGETAGS;
import static jhi.germinate.server.database.codegen.tables.Imagetypes.IMAGETYPES;
import static jhi.germinate.server.database.codegen.tables.Phenotypes.PHENOTYPES;

/**
 * COUSIN: the import of images (replaces ImageImporter of Germinate). A .zip with the template (images.xlsx, or the only
 * .xlsx of the zip) and the images, at its root or in folders.
 * <p>
 * The IMAGES sheet: Type (Germplasm, Trait, Climate, Group), Item (germplasm: name or unique display name; trait and
 * climate: name or short name; group: name), File (its name or its path in the zip), Description, Tags (comma
 * separated), Reference image (Yes/No), Date (YYYY-MM-DD; otherwise the date of its EXIF data, otherwise now). The
 * template of Germinate (Reference Id, Reference Name, Image reference type, Image filename, Image description, Tags)
 * is still read.
 * <p>
 * The rules of the upload of an image (CousinImageFiles): an image the server can read; a group has one image (an SVG
 * without code, a JPEG or a PNG) that replaces the one it has. Everything is stored in one transaction.
 */
public class CousinImageImporter extends AbstractImporter
{
	private static final String SHEET    = "IMAGES";
	private static final String TEMPLATE = "images.xlsx";

	private enum Kind
	{
		GERMPLASM("germinatebase", "Germplasm"),
		TRAIT("phenotypes", "Trait"),
		CLIMATE("climates", "Climate"),
		GROUP("groups", "Group");

		final String table;
		final String label;

		Kind(String table, String label)
		{
			this.table = table;
			this.label = label;
		}

		static Kind of(String value)
		{
			if (StringUtils.isEmpty(value))
				return null;
			String v = value.trim();
			for (Kind kind : values())
			{
				if (v.equalsIgnoreCase(kind.label) || v.equalsIgnoreCase(kind.label + "s") || v.equalsIgnoreCase(kind.table))
					return kind;
			}
			return null;
		}
	}

	private static class Entry
	{
		int          row;
		Kind         kind;
		Integer      foreignId;
		String       item;
		Path         file;
		String       filename;
		String       description;
		List<String> tags = new ArrayList<>();
		boolean      reference;
		Date         date;
	}

	// Lookups: names to ids (a name used by more than one item: null, ambiguous)
	private final Map<String, Integer>      germplasmByName      = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
	private final Map<String, Set<Integer>> germplasmByDisplay   = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
	private final Set<Integer>              germplasmIds         = new HashSet<>();
	private final Map<String, Set<Integer>> traitsByName         = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
	private final Map<String, Set<Integer>> climatesByName       = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
	private final Map<String, Set<Integer>> groupsByName         = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
	private final Map<Integer, String>      groupNames           = new HashMap<>();
	private final Map<String, Integer>      tagIds               = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
	private final Map<String, Integer>      imageTypeIds         = new HashMap<>();
	private final Set<Integer>              traitIds             = new HashSet<>();

	private final List<Entry> entries = new ArrayList<>();

	public CousinImageImporter(Integer importJobId)
	{
		super(importJobId);
	}

	@Override
	protected void prepare()
	{
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			context.select(GERMINATEBASE.ID, GERMINATEBASE.NAME, GERMINATEBASE.DISPLAY_NAME).from(GERMINATEBASE).forEach(r -> {
				germplasmIds.add(r.get(GERMINATEBASE.ID));
				if (!StringUtils.isEmpty(r.get(GERMINATEBASE.NAME)))
					germplasmByName.put(r.get(GERMINATEBASE.NAME), r.get(GERMINATEBASE.ID));
				if (!StringUtils.isEmpty(r.get(GERMINATEBASE.DISPLAY_NAME)))
					germplasmByDisplay.computeIfAbsent(r.get(GERMINATEBASE.DISPLAY_NAME), k -> new HashSet<>()).add(r.get(GERMINATEBASE.ID));
			});
			// Traits and climates: by name, then by short name (a short name never hides the name of another)
			Map<String, Set<Integer>> traitShort = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
			context.select(PHENOTYPES.ID, PHENOTYPES.NAME, PHENOTYPES.SHORT_NAME).from(PHENOTYPES).forEach(r -> {
				traitIds.add(r.get(PHENOTYPES.ID));
				add(traitsByName, r.get(PHENOTYPES.NAME), r.get(PHENOTYPES.ID));
				add(traitShort, r.get(PHENOTYPES.SHORT_NAME), r.get(PHENOTYPES.ID));
			});
			traitShort.forEach((k, v) -> traitsByName.putIfAbsent(k, v));
			Map<String, Set<Integer>> climateShort = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
			context.select(CLIMATES.ID, CLIMATES.NAME, CLIMATES.SHORT_NAME).from(CLIMATES).forEach(r -> {
				add(climatesByName, r.get(CLIMATES.NAME), r.get(CLIMATES.ID));
				add(climateShort, r.get(CLIMATES.SHORT_NAME), r.get(CLIMATES.ID));
			});
			climateShort.forEach((k, v) -> climatesByName.putIfAbsent(k, v));
			context.select(GROUPS.ID, GROUPS.NAME).from(GROUPS).forEach(r -> {
				add(groupsByName, r.get(GROUPS.NAME), r.get(GROUPS.ID));
				groupNames.put(r.get(GROUPS.ID), r.get(GROUPS.NAME));
			});
			context.selectFrom(IMAGETAGS).forEach(t -> tagIds.put(t.getTagName(), t.getId()));
			context.selectFrom(IMAGETYPES).forEach(t -> imageTypeIds.put(t.getReferenceTable(), t.getId()));
		}
		catch (SQLException e)
		{
			e.printStackTrace();
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
		}
	}

	private static void add(Map<String, Set<Integer>> map, String name, Integer id)
	{
		if (!StringUtils.isEmpty(name))
			map.computeIfAbsent(name.trim(), k -> new HashSet<>()).add(id);
	}

	@Override
	protected void checkFile()
	{
		try (FileSystem fs = FileSystems.newFileSystem(getInputFile().toPath(), (ClassLoader) null))
		{
			read(fs, true);
		}
		catch (IOException e)
		{
			e.printStackTrace();
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
		}
	}

	@Override
	protected void importFile()
	{
		File imageFolder = new File(new File(new File(jobDetails.getJobConfig().getBaseFolder(), "images"), "database"), "upload");
		imageFolder.mkdirs();
		List<File> copied = new ArrayList<>();
		List<File> replaced = new ArrayList<>();

		try (FileSystem fs = FileSystems.newFileSystem(getInputFile().toPath(), (ClassLoader) null);
			 Connection conn = Database.getConnection())
		{
			// Read again: the import may run in another process than the check
			entries.clear();
			read(fs, false);
			if (hasImportError())
				return;

			DSLContext context = Database.getContext(conn);
			context.transaction(configuration -> {
				DSLContext tx = DSL.using(configuration);
				File databaseFolder = imageFolder.getParentFile();

				for (Entry entry : entries)
				{
					Integer imageTypeId = imageTypeIds.get(entry.kind.table);
					if (imageTypeId == null)
						throw new IOException("Image type missing: " + entry.kind.table);

					String extension = CousinImageFiles.getExtension(entry.filename);
					File target = new File(imageFolder, UUID.randomUUID() + "." + extension);
					Files.copy(entry.file, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
					copied.add(target);

					// A group has one image: the one it has replaced (its record; its files once all is stored)
					if (entry.kind == Kind.GROUP)
					{
						for (ImagesRecord old : tx.selectFrom(IMAGES).where(IMAGES.IMAGETYPE_ID.eq(imageTypeId)).and(IMAGES.FOREIGN_ID.eq(entry.foreignId)).fetch())
						{
							File oldFile = new File(databaseFolder, old.getPath());
							if (FileUtils.isSubDirectory(databaseFolder, oldFile))
							{
								replaced.add(oldFile);
								replaced.add(new File(oldFile.getParentFile(), "thumbnail-" + oldFile.getName()));
							}
							old.delete();
						}
					}

					Date date = entry.date;
					if (date == null && entry.kind != Kind.GROUP)
						date = ExifUtils.getCreatedOnOrClosest(target);

					ImagesRecord image = tx.newRecord(IMAGES);
					image.setForeignId(entry.foreignId);
					image.setImagetypeId(imageTypeId);
					image.setPath("upload/" + target.getName());
					image.setDescription(!StringUtils.isEmpty(entry.description) ? entry.description : (entry.kind == Kind.GROUP ? groupNames.get(entry.foreignId) : entry.filename));
					image.setIsReference(entry.kind != Kind.GROUP && entry.reference);
					if (date != null)
						image.setCreatedOn(new Timestamp(date.getTime()));
					image.store();

					for (String tag : entry.tags)
					{
						Integer tagId = tagIds.get(tag);
						if (tagId == null)
						{
							ImagetagsRecord record = tx.newRecord(IMAGETAGS);
							record.setTagName(tag);
							record.store();
							tagId = record.getId();
							tagIds.put(tag, tagId);
						}
						tx.insertInto(IMAGE_TO_TAGS, IMAGE_TO_TAGS.IMAGE_ID, IMAGE_TO_TAGS.IMAGETAG_ID)
						  .values(image.getId(), tagId)
						  .onDuplicateKeyIgnore()
						  .execute();
					}
				}
			});

			// The replaced group images: their files removed now that the new ones are stored
			replaced.forEach(File::delete);
		}
		catch (Exception e)
		{
			e.printStackTrace();
			// Nothing stored: the copied files removed
			copied.forEach(File::delete);
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
		}
	}

	@Override
	protected void updateFile()
	{
		importFile();
	}

	/**
	 * Reads the template and the files of the zip into the entries; with report, every problem is reported (the check),
	 * otherwise only those that stop the import
	 */
	private void read(FileSystem fs, boolean report)
			throws IOException
	{
		// The files of the zip (without the folders and files of the system: __MACOSX, .DS_Store, Thumbs.db...)
		Map<String, Path> byPath = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		Map<String, List<Path>> byName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		List<Path> spreadsheets = new ArrayList<>();
		for (Path root : fs.getRootDirectories())
		{
			try (var stream = Files.walk(root))
			{
				stream.filter(Files::isRegularFile).forEach(p -> {
					String path = relative(p);
					if (isSystemFile(path))
						return;
					if (path.toLowerCase(Locale.ROOT).endsWith(".xlsx"))
					{
						spreadsheets.add(p);
						return;
					}
					byPath.put(path, p);
					byName.computeIfAbsent(p.getFileName().toString(), k -> new ArrayList<>()).add(p);
				});
			}
		}

		Path template = spreadsheets.stream().filter(p -> Objects.equals(relative(p).toLowerCase(Locale.ROOT), TEMPLATE)).findFirst()
									.orElse(spreadsheets.size() == 1 ? spreadsheets.get(0) : null);
		if (template == null)
		{
			addImportResult(ImportStatus.IMAGE_TEMPLATE_MISSING, -1, "Image template missing: include it in the .zip file as 'images.xlsx'.");
			return;
		}

		Path unzipped = Files.createTempFile("image-template", ".xlsx");
		Set<Path> used = new HashSet<>();
		Set<Integer> groupsUsed = new HashSet<>();
		try
		{
			Files.copy(template, unzipped, StandardCopyOption.REPLACE_EXISTING);
			try (ReadableWorkbook wb = new ReadableWorkbook(unzipped.toFile()))
			{
				Optional<Sheet> sheet = wb.getSheets().filter(s -> Objects.equals(s.getName(), SHEET)).findFirst();
				if (sheet.isEmpty())
				{
					addImportResult(ImportStatus.GENERIC_MISSING_EXCEL_SHEET, -1, "'" + SHEET + "' sheet not found");
					return;
				}

				List<Row> rows = sheet.get().read();
				if (rows.isEmpty())
				{
					addImportResult(ImportStatus.GENERIC_MISSING_COLUMN, 0, "Missing header row.");
					return;
				}

				Row headers = rows.get(0);
				boolean legacy = Objects.equals(cell(headers, 0), "Reference Id");
				if (!legacy && !Objects.equals(cell(headers, 0), "Type"))
				{
					addImportResult(ImportStatus.GENERIC_MISSING_COLUMN, 0, "Column 'Type' not found at position 1.");
					return;
				}

				for (int i = 1; i < rows.size(); i++)
				{
					Row row = rows.get(i);
					Entry entry = legacy ? readLegacy(row, i) : readRow(row, i);
					if (entry == null)
						continue;

					// The file: its path in the zip, otherwise its name (in one folder only)
					if (StringUtils.isEmpty(entry.filename))
					{
						addImportResult(ImportStatus.GENERIC_MISSING_REQUIRED_VALUE, i, "Required value 'File' not found.");
					}
					else
					{
						String path = entry.filename.replace('\\', '/');
						while (path.startsWith("/"))
							path = path.substring(1);
						Path file = byPath.get(path);
						if (file == null)
						{
							List<Path> named = byName.get(Paths.get(path).getFileName().toString());
							if (named != null && named.size() == 1)
								file = named.get(0);
							else if (named != null && named.size() > 1)
								addImportResult(ImportStatus.GENERIC_DUPLICATE_VALUE, i, "More than one file is named '" + entry.filename + "': use its path in the .zip file.");
						}

						if (file == null)
						{
							if (!byName.containsKey(Paths.get(path).getFileName().toString()))
								addImportResult(ImportStatus.IMAGE_IMAGE_MISSING, i, "Image not found in the .zip file: '" + entry.filename + "'.");
						}
						else if (!used.add(file))
						{
							addImportResult(ImportStatus.GENERIC_DUPLICATE_VALUE, i, "An image file has been specified more than once: " + entry.filename);
						}
						else
						{
							entry.file = file;
							entry.filename = file.getFileName().toString();
							boolean valid = entry.kind == Kind.GROUP
								? CousinImageFiles.isValidGroupImage(file, entry.filename)
								: CousinImageFiles.isReadableImage(file);
							if (!valid)
							{
								// Its real format when known (e.g. an AVIF image named .jpg)
								String format = CousinImageFiles.getUnsupportedFormat(file);
								String actual = format != null ? " (the file is a " + format + " image)" : "";
								addImportResult(ImportStatus.GENERIC_INVALID_DATATYPE, i, entry.kind == Kind.GROUP
									? "Image format not supported for a group, use SVG, JPEG or PNG: " + entry.filename + actual
									: "Image format not supported, use JPEG or PNG: " + entry.filename + actual);
							}
						}
					}

					if (entry.kind == Kind.GROUP && entry.foreignId != null && !groupsUsed.add(entry.foreignId))
						addImportResult(ImportStatus.GENERIC_DUPLICATE_VALUE, i, "A group has one image: '" + entry.item + "' has more than one row.");

					entries.add(entry);
				}
			}
		}
		catch (NullPointerException e)
		{
			e.printStackTrace();
			addImportResult(ImportStatus.GENERIC_MISSING_COLUMN, 0, "Missing header row.");
		}
		finally
		{
			Files.deleteIfExists(unzipped);
		}

		// The images of the zip without a row
		if (report)
		{
			byPath.forEach((path, file) -> {
				if (!used.contains(file))
					addImportResult(ImportStatus.IMAGE_DEFINITION_MISSING, -1, "Image without a row in the template: '" + path + "'.");
			});
		}
	}

	private Entry readRow(Row row, int i)
	{
		String type = cell(row, 0);
		String item = cell(row, 1);
		String file = cell(row, 2);
		String description = cell(row, 3);
		String tags = cell(row, 4);
		String reference = cell(row, 5);
		String date = cell(row, 6);

		if (StringUtils.isEmpty(type) && StringUtils.isEmpty(item) && StringUtils.isEmpty(file))
			return null;

		Entry entry = new Entry();
		entry.row = i;
		entry.item = item;
		entry.filename = file;
		entry.description = description;
		entry.kind = Kind.of(type);

		if (entry.kind == null)
			addImportResult(ImportStatus.GENERIC_INVALID_DATATYPE, i, "Invalid 'Type': " + type + ". Valid values are: Germplasm, Trait, Climate, Group.");
		else if (StringUtils.isEmpty(item))
			addImportResult(ImportStatus.GENERIC_MISSING_REQUIRED_VALUE, i, "Required value 'Item' not found.");
		else
			entry.foreignId = lookup(entry.kind, item, i);

		readTags(entry, tags);

		if (!StringUtils.isEmpty(reference))
		{
			String r = reference.trim().toLowerCase(Locale.ROOT);
			if (Arrays.asList("yes", "y", "true", "1").contains(r))
				entry.reference = true;
			else if (!Arrays.asList("no", "n", "false", "0").contains(r))
				addImportResult(ImportStatus.GENERIC_INVALID_BOOLEAN, i, "Invalid 'Reference image': " + reference + ". Valid values are: Yes, No.");
		}

		if (!StringUtils.isEmpty(date))
		{
			entry.date = parseDate(date);
			if (entry.date == null)
				addImportResult(ImportStatus.GENERIC_INVALID_DATE, i, "Invalid 'Date': " + date + ". Use YYYY-MM-DD.");
		}

		return entry;
	}

	/**
	 * The template of Germinate: Reference Id, Reference Name, Image reference type (germinatebase, phenotypes), Image
	 * filename, Image description, Tags (comma separated list)
	 */
	private Entry readLegacy(Row row, int i)
	{
		String id = cell(row, 0);
		String name = cell(row, 1);
		String type = cell(row, 2);
		String file = cell(row, 3);
		String description = cell(row, 4);
		String tags = cell(row, 5);

		if (StringUtils.isEmpty(id) && StringUtils.isEmpty(name) && StringUtils.isEmpty(file))
			return null;

		Entry entry = new Entry();
		entry.row = i;
		entry.item = !StringUtils.isEmpty(name) ? name : id;
		entry.filename = file;
		entry.description = description;
		entry.kind = Kind.of(type);

		if (entry.kind != Kind.GERMPLASM && entry.kind != Kind.TRAIT)
		{
			addImportResult(ImportStatus.GENERIC_INVALID_DATATYPE, i, "Invalid 'Image reference type': " + type + ". Valid values are: [germinatebase, phenotypes]");
			entry.kind = null;
		}
		else if (!StringUtils.isEmpty(id))
		{
			try
			{
				int intId = Integer.parseInt(id);
				boolean exists = entry.kind == Kind.GERMPLASM ? germplasmIds.contains(intId) : traitIds.contains(intId);
				if (exists)
					entry.foreignId = intId;
				else
					addImportResult(ImportStatus.GENERIC_INVALID_REFERENCE, i, "A referenced id is not valid. Make sure to only reference database ids that actually exist: " + intId);
			}
			catch (NumberFormatException e)
			{
				addImportResult(ImportStatus.GENERIC_INVALID_DATATYPE, i, "The specified 'Reference Id' is not of type integer: " + id);
			}
		}
		else if (!StringUtils.isEmpty(name))
		{
			entry.foreignId = lookup(entry.kind, name, i);
		}
		else
		{
			addImportResult(ImportStatus.GENERIC_MISSING_REQUIRED_VALUE, i, "Either 'Reference Id' or 'Reference Name' have to be defined.");
		}

		readTags(entry, tags);
		return entry;
	}

	private void readTags(Entry entry, String tags)
	{
		if (StringUtils.isEmpty(tags))
			return;
		Set<String> seen = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		for (String tag : tags.split(","))
		{
			String t = tag.trim();
			if (!t.isEmpty() && seen.add(t))
				entry.tags.add(t);
		}
	}

	private Integer lookup(Kind kind, String item, int i)
	{
		String name = item.trim();
		switch (kind)
		{
			case GERMPLASM:
			{
				Integer id = germplasmByName.get(name);
				if (id != null)
					return id;
				Set<Integer> ids = germplasmByDisplay.get(name);
				if (ids != null && ids.size() == 1)
					return ids.iterator().next();
				if (ids != null)
					addImportResult(ImportStatus.GENERIC_DISPLAY_NAME_USED_BUT_NOT_UNIQUE, i, name);
				else
					addImportResult(ImportStatus.GENERIC_INVALID_GERMPLASM, i, name);
				return null;
			}
			case TRAIT:
				return unique(traitsByName, name, "trait", i);
			case CLIMATE:
				return unique(climatesByName, name, "climate", i);
			case GROUP:
				return unique(groupsByName, name, "group", i);
			default:
				return null;
		}
	}

	private Integer unique(Map<String, Set<Integer>> map, String name, String what, int i)
	{
		Set<Integer> ids = map.get(name);
		if (ids == null || ids.isEmpty())
		{
			addImportResult(ImportStatus.GENERIC_INVALID_REFERENCE, i, "No " + what + " named '" + name + "'.");
			return null;
		}
		if (ids.size() > 1)
		{
			addImportResult(ImportStatus.GENERIC_INVALID_REFERENCE, i, "More than one " + what + " is named '" + name + "'.");
			return null;
		}
		return ids.iterator().next();
	}

	/**
	 * YYYY-MM-DD, or the date of Excel (a number of days since 1899-12-30)
	 */
	private static Date parseDate(String value)
	{
		String v = value.trim();
		if (v.matches("\\d{4}-\\d{2}-\\d{2}"))
		{
			SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd");
			sdf.setLenient(false);
			try
			{
				return sdf.parse(v);
			}
			catch (ParseException e)
			{
				return null;
			}
		}
		if (v.matches("\\d+(\\.\\d+)?"))
		{
			double days = Double.parseDouble(v);
			if (days < 1 || days > 2958465)
				return null;
			Calendar c = Calendar.getInstance();
			c.clear();
			c.set(1899, Calendar.DECEMBER, 30);
			c.add(Calendar.DATE, (int) Math.floor(days));
			return c.getTime();
		}
		return null;
	}

	private static String relative(Path p)
	{
		String path = p.toString().replace('\\', '/');
		while (path.startsWith("/"))
			path = path.substring(1);
		return path;
	}

	private static boolean isSystemFile(String path)
	{
		for (String part : path.split("/"))
		{
			if (part.startsWith(".") || part.startsWith("~$") || Objects.equals(part, "__MACOSX") || part.equalsIgnoreCase("Thumbs.db") || part.equalsIgnoreCase("desktop.ini"))
				return true;
		}
		return false;
	}

	private static String cell(Row r, int index)
	{
		try
		{
			String value = r.getCellText(index);
			if (value == null)
				return null;
			value = value.replace(" ", " ").replaceAll("\\r?\\n", " ").trim();
			return value.isEmpty() ? null : value;
		}
		catch (Exception e)
		{
			return null;
		}
	}

	@Override
	protected void postImport()
	{
		Set<Integer> germplasm = new HashSet<>();
		Set<Integer> traits = new HashSet<>();
		Set<Integer> climates = new HashSet<>();
		Set<Integer> groups = new HashSet<>();
		for (Entry entry : entries)
		{
			switch (entry.kind)
			{
				case GERMPLASM -> germplasm.add(entry.foreignId);
				case TRAIT -> traits.add(entry.foreignId);
				case CLIMATE -> climates.add(entry.foreignId);
				case GROUP -> groups.add(entry.foreignId);
			}
		}
		importJobStats.setGermplasm(germplasm.size());
		importJobStats.setTraits(traits.size());
		importJobStats.setClimates(climates.size());
		importJobStats.setGroups(groups.size());
		importJobStats.setImages(entries.size());

		// A backup of the uploaded file, as a data resource (as the image import of Germinate)
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			FileresourcetypesRecord type = context.selectFrom(FILERESOURCETYPES).where(FILERESOURCETYPES.NAME.eq("Dataset resource")).and(FILERESOURCETYPES.DESCRIPTION.eq("Automatically created linked backups of uploaded data resources.")).fetchAny();

			if (type == null)
			{
				type = context.newRecord(FILERESOURCETYPES);
				type.setName("Dataset resource");
				type.setDescription("Automatically created linked backups of uploaded data resources.");
				type.setCreatedOn(new Timestamp(System.currentTimeMillis()));
				type.store();
			}

			File source = getInputFile();
			File typeFolder = new File(new File(new File(jobDetails.getJobConfig().getBaseFolder(), "data"), "download"), Integer.toString(type.getId()));
			typeFolder.mkdirs();

			FileresourcesRecord fileRes = context.newRecord(FILERESOURCES);
			fileRes.setName(this.jobDetails.getOriginalFilename());
			fileRes.setPath(source.getName());
			fileRes.setFilesize(source.length());
			fileRes.setDescription("Automatic upload backup.");
			fileRes.setFileresourcetypeId(type.getId());
			fileRes.setCreatedOn(new Timestamp(System.currentTimeMillis()));
			fileRes.setUpdatedOn(new Timestamp(System.currentTimeMillis()));
			fileRes.store();

			File target = new File(typeFolder, fileRes.getId() + "-" + source.getName());
			fileRes.setPath(target.getName());
			fileRes.store();

			importJobStats.setFileResourceId(fileRes.getId());

			Files.copy(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
		}
		catch (SQLException | IOException e)
		{
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, "Failed to create file resource for dataset: " + e.getMessage());
		}
	}
}
