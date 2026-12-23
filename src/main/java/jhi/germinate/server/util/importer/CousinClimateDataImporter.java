package jhi.germinate.server.util.importer;

import com.google.gson.Gson;
import jhi.germinate.server.Database;
import jhi.germinate.server.database.pojo.*;
import jhi.germinate.server.util.CousinDatasetUpload;
import jhi.germinate.server.util.StringUtils;
import org.dhatim.fastexcel.reader.*;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import java.io.File;
import java.sql.*;
import java.util.*;
import java.util.stream.Collectors;

import static jhi.germinate.server.database.codegen.tables.Datasetlocations.DATASETLOCATIONS;
import static jhi.germinate.server.database.codegen.tables.Datasets.DATASETS;

/**
 * COUSIN: the climate import of Germinate (ClimateDataImporter, unchanged) and then the constraints of each climate of the
 * ENVIRONMENTAL VARIABLES sheet (or CLIMATES, as ClimateDataImporter reads them): minimum, maximum, categories, as the
 * trait import does for a trait, into climates.restrictions (the JSON of phenotypes.restrictions). Their columns: those of the traits ("Min (only for numeric traits)", "Max (only for
 * numeric traits)", "Trait categories (comma separated)"), their climate versions or simply "Min", "Max", "Categories".
 * The categories: values separated by commas (one set), or the JSON of the trait import ([["low", "high"], ["1", "2"]]).
 * Checked with the file (errors of the import); a climate without any of them keeps no constraints.
 * The dataset given on the upload page (CousinDatasetUpload, as CousinTraitDataImporter): an existing climate dataset
 * the user can add to, or a new one, given to the import of Germinate; the locations of the file linked to it. A file of
 * the legacy template confirmed on the page (upload.legacy): imported as Germinate does (the dataset of its METADATA
 * sheet, the state of the page), a dataset it creates then named "<Title> (Legacy)".
 */
public class CousinClimateDataImporter extends ClimateDataImporter
{
	// The sheet of the climates, in the order ClimateDataImporter looks for it
	private static final String[] SHEETS     = {"ENVIRONMENTAL VARIABLES", "CLIMATES"};
	private static final String[] NAME       = {"Name"};
	private static final String[] MINIMUM    = {"Min (only for numeric climates)", "Min (only for numeric traits)", "Minimum", "Min"};
	private static final String[] MAXIMUM    = {"Max (only for numeric climates)", "Max (only for numeric traits)", "Maximum", "Max"};
	private static final String[] CATEGORIES = {"Climate categories (comma separated)", "Trait categories (comma separated)", "Categories"};

	private static final Gson GSON = new Gson();

	private CousinDatasetUpload upload;

	public CousinClimateDataImporter(Integer importJobId)
	{
		super(importJobId);
	}

	@Override
	protected void prepare()
	{
		super.prepare();
		File input = getInputFile();
		upload = input == null ? null : CousinDatasetUpload.read(input.getParentFile());
	}

	@Override
	protected void checkFile(ReadableWorkbook wb)
	{
		super.checkFile(wb);
		// The constraints read (their errors reported); nothing stored
		readRestrictions(wb, true);
		checkUpload();
	}

	/** The dataset given on the upload page (as CousinTraitDataImporter) */
	private boolean checkUpload()
	{
		if (upload == null)
		{
			addImportResult(ImportStatus.GENERIC_MISSING_REQUIRED_VALUE, -1, "No dataset given: choose one or add a new one on the upload page.");
			return false;
		}
		if (upload.legacy)
			return true;
		try (Connection conn = Database.getConnection())
		{
			boolean ok = true;
			for (String problem : upload.problems(Database.getContext(conn)))
			{
				addImportResult(ImportStatus.GENERIC_INVALID_REFERENCE, -1, problem);
				ok = false;
			}
			return ok;
		}
		catch (SQLException e)
		{
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
			return false;
		}
	}

	@Override
	protected void importFile(ReadableWorkbook wb)
	{
		// Checked again: the import may run in another process than the check
		if (!checkUpload())
			return;

		if (upload.legacy)
		{
			importLegacy(wb);
			storeRestrictions(wb);
			return;
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			// The dataset (new one, its experiment, license, collaborators) in one transaction
			datasetId = context.transactionResult(configuration -> upload.apply(DSL.using(configuration)));
			dataset = context.selectFrom(DATASETS).where(DATASETS.ID.eq(datasetId)).fetchOne();
		}
		catch (SQLException e)
		{
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
			return;
		}

		super.importFile(wb);
		storeRestrictions(wb);

		// The locations of the file, linked to the dataset
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			for (Integer locationId : locationNameToId.values())
			{
				if (!context.fetchExists(DATASETLOCATIONS, DATASETLOCATIONS.DATASET_ID.eq(dataset.getId()).and(DATASETLOCATIONS.LOCATION_ID.eq(locationId))))
					context.insertInto(DATASETLOCATIONS, DATASETLOCATIONS.DATASET_ID, DATASETLOCATIONS.LOCATION_ID).values(dataset.getId(), locationId).execute();
			}
		}
		catch (SQLException e)
		{
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
		}
	}

	/** The import of Germinate as it is; the dataset it created (not one it found) named "<Title> (Legacy)" */
	private void importLegacy(ReadableWorkbook wb)
	{
		Integer lastId;
		try (Connection conn = Database.getConnection())
		{
			lastId = Database.getContext(conn).select(DSL.max(DATASETS.ID)).from(DATASETS).fetchOne(0, Integer.class);
		}
		catch (SQLException e)
		{
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
			return;
		}

		super.importFile(wb);

		if (dataset == null || (lastId != null && dataset.getId() <= lastId))
			return;
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			String name = CousinDatasetUpload.legacyName(context, dataset.getName());
			context.update(DATASETS).set(DATASETS.NAME, name).where(DATASETS.ID.eq(dataset.getId())).execute();
			dataset.setName(name);
		}
		catch (SQLException e)
		{
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
		}
	}

	@Override
	protected void updateFile(ReadableWorkbook wb)
	{
		super.updateFile(wb);
		storeRestrictions(wb);
	}

	private void storeRestrictions(ReadableWorkbook wb)
	{
		Map<String, TraitRestrictions> restrictions = readRestrictions(wb, false);
		if (restrictions.isEmpty())
			return;

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			restrictions.forEach((name, r) -> context.update(DSL.table(DSL.name("climates")))
													 .set(DSL.field(DSL.name("restrictions"), String.class), GSON.toJson(r))
													 .where(DSL.field(DSL.name("name"), String.class).eq(name))
													 .execute());
		}
		catch (SQLException e)
		{
			e.printStackTrace();
		}
	}

	/**
	 * The constraints of the climates of the ENVIRONMENTAL VARIABLES (or CLIMATES) sheet: { name: restrictions } (only those with some); report: the
	 * errors added to the result of the import
	 */
	private Map<String, TraitRestrictions> readRestrictions(ReadableWorkbook wb, boolean report)
	{
		Map<String, TraitRestrictions> result = new LinkedHashMap<>();
		Optional<Sheet> sheet = Optional.empty();
		for (String name : SHEETS)
		{
			sheet = wb.getSheets().filter(s -> name.equalsIgnoreCase(s.getName())).findFirst();
			if (sheet.isPresent())
				break;
		}
		if (sheet.isEmpty())
			return result;

		try
		{
			List<Row> rows = sheet.get().openStream().collect(Collectors.toList());
			if (rows.isEmpty())
				return result;

			Row header = rows.get(0);
			Integer nameIndex = findColumn(header, NAME);
			Integer minIndex = findColumn(header, MINIMUM);
			Integer maxIndex = findColumn(header, MAXIMUM);
			Integer categoriesIndex = findColumn(header, CATEGORIES);
			// No column of constraints: nothing to do
			if (nameIndex == null || (minIndex == null && maxIndex == null && categoriesIndex == null))
				return result;

			for (int i = 1; i < rows.size(); i++)
			{
				Row row = rows.get(i);
				String name = cell(row, nameIndex);
				if (StringUtils.isEmpty(name))
					continue;

				TraitRestrictions r = new TraitRestrictions();
				boolean any = false;

				String categories = cell(row, categoriesIndex);
				if (!StringUtils.isEmpty(categories))
				{
					String[][] parsed = parseCategories(categories);
					if (parsed == null)
					{
						if (report)
							addImportResult(ImportStatus.TRIALS_INVALID_TRAIT_CATEGORIES, row.getRowNum(), categories);
					}
					else
					{
						r.setCategories(parsed);
						any = true;
					}
				}

				String min = cell(row, minIndex);
				if (!StringUtils.isEmpty(min))
				{
					try
					{
						r.setMin(Double.parseDouble(min.replace(',', '.')));
						any = true;
					}
					catch (NumberFormatException e)
					{
						if (report)
							addImportResult(ImportStatus.GENERIC_INVALID_NUMBER, row.getRowNum(), min);
					}
				}

				String max = cell(row, maxIndex);
				if (!StringUtils.isEmpty(max))
				{
					try
					{
						r.setMax(Double.parseDouble(max.replace(',', '.')));
						any = true;
					}
					catch (NumberFormatException e)
					{
						if (report)
							addImportResult(ImportStatus.GENERIC_INVALID_NUMBER, row.getRowNum(), max);
					}
				}

				if (any)
					result.put(name.trim(), r);
			}
		}
		catch (Exception e)
		{
			e.printStackTrace();
		}

		return result;
	}

	/**
	 * The categories: the JSON of the trait import ([["a", "b"], ["1", "2"]] or ["a", "b"]), else values separated by
	 * commas (one set); null when there is no value
	 */
	private static String[][] parseCategories(String text)
	{
		String value = text.trim();
		if (value.startsWith("["))
		{
			try
			{
				return GSON.fromJson(value, String[][].class);
			}
			catch (Exception e)
			{
				try
				{
					return new String[][]{GSON.fromJson(value, String[].class)};
				}
				catch (Exception ignored)
				{
					return null;
				}
			}
		}
		String[] values = Arrays.stream(value.split(",")).map(String::trim).filter(v -> !v.isEmpty()).toArray(String[]::new);
		return values.length > 0 ? new String[][]{values} : null;
	}

	private static Integer findColumn(Row header, String[] names)
	{
		for (String name : names)
		{
			for (int i = 0; i < header.getCellCount(); i++)
			{
				String value = header.getCellText(i);
				if (value != null && value.trim().equalsIgnoreCase(name))
					return i;
			}
		}
		return null;
	}

	private static String cell(Row row, Integer index)
	{
		if (index == null || index >= row.getCellCount())
			return null;
		String value = row.getCellText(index);
		return value == null ? null : value.trim();
	}
}
