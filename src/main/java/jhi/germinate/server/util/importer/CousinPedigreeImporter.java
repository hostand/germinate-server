package jhi.germinate.server.util.importer;

import jhi.germinate.server.Database;
import jhi.germinate.server.database.codegen.enums.PedigreesRelationshipType;
import jhi.germinate.server.database.codegen.tables.records.*;
import jhi.germinate.server.database.pojo.*;
import jhi.germinate.server.util.*;
import org.dhatim.fastexcel.reader.*;
import org.dhatim.fastexcel.reader.Row;
import org.dhatim.fastexcel.reader.Sheet;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import java.io.*;
import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Datasetfileresources.DATASETFILERESOURCES;
import static jhi.germinate.server.database.codegen.tables.Datasets.DATASETS;
import static jhi.germinate.server.database.codegen.tables.Germinatebase.GERMINATEBASE;
import static jhi.germinate.server.database.codegen.tables.Pedigreedefinitions.PEDIGREEDEFINITIONS;
import static jhi.germinate.server.database.codegen.tables.Pedigreedescriptions.PEDIGREEDESCRIPTIONS;
import static jhi.germinate.server.database.codegen.tables.Pedigreenotations.PEDIGREENOTATIONS;
import static jhi.germinate.server.database.codegen.tables.Pedigrees.PEDIGREES;

/**
 * COUSIN: the import of pedigree data (replaces PedigreeImporter of Germinate).
 * <p>
 * The dataset is given on the upload page (CousinDatasetUpload): an existing pedigree dataset the user can add to, or
 * a new one created with the data. The template (CousinPedigreeTemplateResource):
 * <ul>
 *     <li>PARENTS: Germplasm, Female parent, Male parent, Parents' sex known? (Yes or empty: female F, male M; No: both
 *     OTHER), Crossing procedure. A germplasm once, at least one parent, never its own parent.</li>
 *     <li>STRINGS (optional): Germplasm, Pedigree string, Notation. A notation not in the database is created (a
 *     warning); MCPD is that of the MCPD import and refused. A germplasm once per notation; line breaks removed.</li>
 * </ul>
 * In the dataset: parents or a string already there and the same are left out (the same file twice adds nothing);
 * different ones are an error. Parents that make a cycle (a germplasm its own ancestor) are an error. Different parents
 * in another dataset, and parents whose names are not in the string of the germplasm, are warnings.
 * <p>
 * The template of Germinate (DATA: ACCENUMB, Parent 1, Parent 2, Crossing procedure; DATA-STRING: ACCENUMB, string,
 * notation) still works: its parents are stored without sex. Its METADATA, COLLABORATORS etc. are read by the page.
 * <p>
 * Everything (the dataset, its experiment, license, collaborators, the data) is stored in one transaction: nothing
 * while a row has an error.
 */
public class CousinPedigreeImporter extends AbstractExcelImporter
{
	private static final int BATCH = 5000;

	private static class ParentRow
	{
		int     row;
		Integer germplasmId;
		Integer femaleId;
		Integer maleId;
		boolean sexKnown;
		String  procedure;
		boolean skip;
		// Other parents in the dataset: an error already
		boolean conflict;
	}

	private static class StringRow
	{
		int     row;
		Integer germplasmId;
		String  definition;
		String  notation;
		boolean skip;
	}

	private final Map<String, Set<Integer>> germplasmByName    = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
	private final Map<String, Set<Integer>> germplasmByDisplay = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
	private final Map<Integer, String[]>    germplasmNames     = new HashMap<>();
	private final Map<String, Integer>      notationIds        = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

	private final List<ParentRow> parents = new ArrayList<>();
	private final List<StringRow> strings = new ArrayList<>();

	private CousinDatasetUpload upload;
	private Integer             datasetId;

	public CousinPedigreeImporter(Integer importJobId)
	{
		super(importJobId);
	}

	@Override
	protected void prepare()
	{
		File input = getInputFile();
		upload = input == null ? null : CousinDatasetUpload.read(input.getParentFile());

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			context.select(GERMINATEBASE.ID, GERMINATEBASE.NAME, GERMINATEBASE.DISPLAY_NAME).from(GERMINATEBASE).forEach(r -> {
				add(germplasmByName, r.value2(), r.value1());
				add(germplasmByDisplay, r.value3(), r.value1());
				germplasmNames.put(r.value1(), new String[]{r.value2(), r.value3()});
			});
			context.selectFrom(PEDIGREENOTATIONS).forEach(n -> notationIds.put(n.getName(), n.getId()));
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
			map.computeIfAbsent(name.trim(), n -> new HashSet<>()).add(id);
	}

	private void warn(ImportStatus status, int row, String message)
	{
		addImportResult(status, row, message, ImportResult.StatusType.WARNING);
	}

	// Every message kept: Germinate keeps the first of a status only, so a warning would hide a later error of the same
	// status (and let the import run)
	private final List<ImportResult> results = new ArrayList<>();

	@Override
	protected void addImportResult(ImportStatus status, int rowIndex, String message)
	{
		addImportResult(status, rowIndex, message, ImportResult.StatusType.ERROR);
	}

	@Override
	protected void addImportResult(ImportStatus status, int rowIndex, String message, ImportResult.StatusType type)
	{
		boolean known = results.stream().anyMatch(r -> r.getStatus() == status && r.getRowIndex() == rowIndex && Objects.equals(r.getMessage(), message) && r.getType() == type);
		if (!known)
			results.add(new ImportResult(status, rowIndex, message, type));
	}

	@Override
	protected boolean hasImportError()
	{
		return results.stream().anyMatch(r -> r.getType() == ImportResult.StatusType.ERROR);
	}

	@Override
	protected List<ImportResult> getImportResult()
	{
		return new ArrayList<>(results);
	}

	/** A germplasm by name, else by a unique display name; null (and an error) when not found */
	private Integer germplasm(String value, int row, String column)
	{
		String name = value.trim();
		Set<Integer> ids = germplasmByName.get(name);
		if (ids != null && ids.size() == 1)
			return ids.iterator().next();
		ids = germplasmByDisplay.get(name);
		if (ids == null || ids.isEmpty())
		{
			addImportResult(ImportStatus.GENERIC_INVALID_GERMPLASM, row, column + ": " + name);
			return null;
		}
		if (ids.size() > 1)
		{
			addImportResult(ImportStatus.GENERIC_DISPLAY_NAME_USED_BUT_NOT_UNIQUE, row, column + ": " + name);
			return null;
		}
		return ids.iterator().next();
	}

	private String label(Integer germplasmId)
	{
		String[] names = germplasmNames.get(germplasmId);
		return names == null ? String.valueOf(germplasmId) : names[0];
	}

	@Override
	protected void checkFile(ReadableWorkbook wb)
	{
		read(wb);
	}

	private void read(ReadableWorkbook wb)
	{
		parents.clear();
		strings.clear();

		// The dataset given on the page
		if (upload == null)
		{
			addImportResult(ImportStatus.GENERIC_MISSING_REQUIRED_VALUE, -1, "No dataset given: choose one or add a new one on the upload page.");
			return;
		}
		try (Connection conn = Database.getConnection())
		{
			for (String problem : upload.problems(Database.getContext(conn)))
				addImportResult(ImportStatus.GENERIC_INVALID_REFERENCE, -1, problem);
		}
		catch (SQLException e)
		{
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
			return;
		}
		datasetId = upload.datasetId;

		Sheet parentSheet = wb.findSheet("PARENTS").orElse(null);
		Sheet stringSheet = wb.findSheet("STRINGS").orElse(null);
		boolean legacy = parentSheet == null && stringSheet == null;
		if (legacy)
		{
			parentSheet = wb.findSheet("DATA").orElse(null);
			stringSheet = wb.findSheet("DATA-STRING").orElse(null);
			if (parentSheet == null && stringSheet == null)
			{
				addImportResult(ImportStatus.GENERIC_MISSING_EXCEL_SHEET, -1, "PARENTS");
				return;
			}
		}

		try
		{
			if (parentSheet != null)
				readParents(parentSheet, legacy);
			if (stringSheet != null)
				readStrings(stringSheet);
		}
		catch (IOException e)
		{
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
			return;
		}

		if (parents.isEmpty() && strings.isEmpty() && !hasImportError())
			addImportResult(ImportStatus.GENERIC_MISSING_REQUIRED_VALUE, -1, "The file has no pedigree rows.");

		if (!hasImportError())
			checkAgainstDatabase();
	}

	private void readParents(Sheet sheet, boolean legacy)
			throws IOException
	{
		Map<Integer, Integer> seen = new HashMap<>();
		List<Row> rows = sheet.read();
		for (int i = 1; i < rows.size(); i++)
		{
			Row r = rows.get(i);
			if (allCellsEmpty(r))
				continue;
			int rowNum = r.getRowNum();

			String g = getCellValue(r, 0);
			String female = getCellValue(r, 1);
			String male = getCellValue(r, 2);
			String sex = legacy ? "No" : getCellValue(r, 3);
			String procedure = getCellValue(r, legacy ? 3 : 4);

			if (StringUtils.isEmpty(g))
			{
				addImportResult(ImportStatus.GENERIC_MISSING_REQUIRED_VALUE, rowNum, "Germplasm");
				continue;
			}
			if (StringUtils.isEmpty(female) && StringUtils.isEmpty(male))
			{
				addImportResult(ImportStatus.GENERIC_MISSING_REQUIRED_VALUE, rowNum, g.trim() + ": at least one parent");
				continue;
			}

			ParentRow row = new ParentRow();
			row.row = rowNum;
			row.germplasmId = germplasm(g, rowNum, "Germplasm");
			row.femaleId = StringUtils.isEmpty(female) ? null : germplasm(female, rowNum, legacy ? "Parent 1" : "Female parent");
			row.maleId = StringUtils.isEmpty(male) ? null : germplasm(male, rowNum, legacy ? "Parent 2" : "Male parent");
			row.procedure = StringUtils.isEmpty(procedure) ? null : procedure.trim();

			if (StringUtils.isEmpty(sex) || sex.trim().equalsIgnoreCase("yes") || sex.trim().equalsIgnoreCase("y"))
				row.sexKnown = true;
			else if (sex.trim().equalsIgnoreCase("no") || sex.trim().equalsIgnoreCase("n"))
				row.sexKnown = false;
			else
				addImportResult(ImportStatus.GENERIC_INVALID_BOOLEAN, rowNum, "Parents' sex known? " + sex.trim() + " (Yes or No)");

			if (row.germplasmId == null)
				continue;
			if (Objects.equals(row.germplasmId, row.femaleId) || Objects.equals(row.germplasmId, row.maleId))
				addImportResult(ImportStatus.GENERIC_INVALID_REFERENCE, rowNum, g.trim() + " is its own parent");

			Integer previous = seen.putIfAbsent(row.germplasmId, rowNum);
			if (previous != null)
				addImportResult(ImportStatus.GENERIC_DUPLICATE_VALUE, rowNum, g.trim() + " (also row " + previous + ")");

			parents.add(row);
		}
	}

	private void readStrings(Sheet sheet)
			throws IOException
	{
		Map<String, Integer> seen = new HashMap<>();
		Set<String> newNotations = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		List<Row> rows = sheet.read();
		for (int i = 1; i < rows.size(); i++)
		{
			Row r = rows.get(i);
			if (allCellsEmpty(r))
				continue;
			int rowNum = r.getRowNum();

			String g = getCellValue(r, 0);
			String definition = getCellValue(r, 1);
			String notation = getCellValue(r, 2);

			if (StringUtils.isEmpty(g))
				addImportResult(ImportStatus.GENERIC_MISSING_REQUIRED_VALUE, rowNum, "Germplasm");
			if (StringUtils.isEmpty(definition))
				addImportResult(ImportStatus.GENERIC_MISSING_REQUIRED_VALUE, rowNum, "Pedigree string");
			if (StringUtils.isEmpty(notation))
				addImportResult(ImportStatus.GENERIC_MISSING_REQUIRED_VALUE, rowNum, "Notation");
			if (StringUtils.isEmpty(g) || StringUtils.isEmpty(definition) || StringUtils.isEmpty(notation))
				continue;

			notation = notation.trim();
			if (notation.equalsIgnoreCase(CousinDatasetUpload.MCPD_DATASET))
			{
				addImportResult(ImportStatus.GENERIC_INVALID_REFERENCE, rowNum, "Notation MCPD is that of the MCPD import (its ANCEST field)");
				continue;
			}
			if (!notationIds.containsKey(notation) && newNotations.add(notation))
				warn(ImportStatus.GENERIC_INVALID_REFERENCE, rowNum, "New notation, it will be created: " + notation);

			StringRow row = new StringRow();
			row.row = rowNum;
			row.germplasmId = germplasm(g, rowNum, "Germplasm");
			row.definition = definition.replaceAll("[\\r\\n]+", " ").trim();
			row.notation = notation;
			if (row.germplasmId == null)
				continue;

			Integer previous = seen.putIfAbsent(row.germplasmId + "|" + notation.toLowerCase(Locale.ROOT), rowNum);
			if (previous != null)
				addImportResult(ImportStatus.GENERIC_DUPLICATE_VALUE, rowNum, g.trim() + " / " + notation + " (also row " + previous + ")");

			strings.add(row);
		}
	}

	/** The relations of a row: "parent|type" */
	private static Set<String> relations(ParentRow row)
	{
		Set<String> result = new HashSet<>();
		if (row.femaleId != null && Objects.equals(row.femaleId, row.maleId))
		{
			result.add(row.femaleId + "|" + PedigreesRelationshipType.OTHER.name());
			return result;
		}
		if (row.femaleId != null)
			result.add(row.femaleId + "|" + (row.sexKnown ? PedigreesRelationshipType.F : PedigreesRelationshipType.OTHER).name());
		if (row.maleId != null)
			result.add(row.maleId + "|" + (row.sexKnown ? PedigreesRelationshipType.M : PedigreesRelationshipType.OTHER).name());
		return result;
	}

	private static Set<Integer> parentIds(ParentRow row)
	{
		Set<Integer> result = new HashSet<>();
		if (row.femaleId != null)
			result.add(row.femaleId);
		if (row.maleId != null)
			result.add(row.maleId);
		return result;
	}

	private void checkAgainstDatabase()
	{
		Set<Integer> ids = new HashSet<>();
		parents.forEach(p -> ids.add(p.germplasmId));
		strings.forEach(s -> ids.add(s.germplasmId));

		// child -> parents, in the dataset (the tree of the dataset); "parent|type" per child in the dataset
		Map<Integer, Set<Integer>> tree = new HashMap<>();
		Map<Integer, Set<String>> inDataset = new HashMap<>();
		// child -> parents per other dataset
		Map<Integer, Map<Integer, Set<Integer>>> elsewhere = new HashMap<>();
		Map<String, String> definitions = new HashMap<>();

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			if (datasetId != null)
			{
				context.select(PEDIGREES.GERMINATEBASE_ID, PEDIGREES.PARENT_ID, PEDIGREES.RELATIONSHIP_TYPE)
					   .from(PEDIGREES).where(PEDIGREES.DATASET_ID.eq(datasetId))
					   .forEach(r -> {
						   tree.computeIfAbsent(r.value1(), k -> new HashSet<>()).add(r.value2());
						   inDataset.computeIfAbsent(r.value1(), k -> new HashSet<>()).add(r.value2() + "|" + r.value3().name());
					   });
				context.select(PEDIGREEDEFINITIONS.GERMINATEBASE_ID, PEDIGREENOTATIONS.NAME, PEDIGREEDEFINITIONS.DEFINITION)
					   .from(PEDIGREEDEFINITIONS).leftJoin(PEDIGREENOTATIONS).on(PEDIGREENOTATIONS.ID.eq(PEDIGREEDEFINITIONS.PEDIGREENOTATION_ID))
					   .where(PEDIGREEDEFINITIONS.DATASET_ID.eq(datasetId))
					   .forEach(r -> definitions.put(r.value1() + "|" + String.valueOf(r.value2()).toLowerCase(Locale.ROOT), r.value3()));
			}
			if (!ids.isEmpty())
			{
				context.select(PEDIGREES.GERMINATEBASE_ID, PEDIGREES.DATASET_ID, PEDIGREES.PARENT_ID)
					   .from(PEDIGREES)
					   .where(PEDIGREES.GERMINATEBASE_ID.in(ids))
					   .and(datasetId == null ? DSL.trueCondition() : PEDIGREES.DATASET_ID.ne(datasetId))
					   .forEach(r -> elsewhere.computeIfAbsent(r.value1(), k -> new HashMap<>()).computeIfAbsent(r.value2(), k -> new HashSet<>()).add(r.value3()));
			}
		}
		catch (SQLException e)
		{
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
			return;
		}

		for (ParentRow row : parents)
		{
			Set<String> wanted = relations(row);
			Set<String> present = inDataset.get(row.germplasmId);
			if (present != null && !present.isEmpty())
			{
				if (present.equals(wanted))
					row.skip = true;
				else
				{
					row.conflict = true;
					addImportResult(ImportStatus.GENERIC_INVALID_REFERENCE, row.row, label(row.germplasmId) + " already has other parents in this dataset");
				}
				continue;
			}

			Map<Integer, Set<Integer>> others = elsewhere.get(row.germplasmId);
			if (others != null)
			{
				Set<Integer> mine = parentIds(row);
				others.forEach((otherDataset, otherParents) -> {
					if (!otherParents.equals(mine))
						warn(ImportStatus.GENERIC_INVALID_REFERENCE, row.row, label(row.germplasmId) + " has other parents in dataset " + otherDataset);
				});
			}

			tree.computeIfAbsent(row.germplasmId, k -> new HashSet<>()).addAll(parentIds(row));
		}

		// Cycles: a germplasm among the ancestors of one of its parents
		for (ParentRow row : parents)
		{
			if (row.skip || row.conflict)
				continue;
			for (Integer parent : parentIds(row))
			{
				if (isAncestor(tree, row.germplasmId, parent))
				{
					addImportResult(ImportStatus.GENERIC_INVALID_REFERENCE, row.row, label(row.germplasmId) + " would be its own ancestor (through " + label(parent) + ")");
					break;
				}
			}
		}

		Map<Integer, ParentRow> parentsByGermplasm = new HashMap<>();
		parents.forEach(p -> parentsByGermplasm.put(p.germplasmId, p));

		for (StringRow row : strings)
		{
			String present = definitions.get(row.germplasmId + "|" + row.notation.toLowerCase(Locale.ROOT));
			if (present != null)
			{
				if (present.trim().equals(row.definition))
					row.skip = true;
				else
					addImportResult(ImportStatus.GENERIC_INVALID_REFERENCE, row.row, label(row.germplasmId) + " already has another " + row.notation + " string in this dataset");
				continue;
			}

			// The names of its parents (PARENTS) in its string
			ParentRow p = parentsByGermplasm.get(row.germplasmId);
			if (p != null)
			{
				String text = row.definition.toLowerCase(Locale.ROOT);
				for (Integer parent : parentIds(p))
				{
					String[] names = germplasmNames.get(parent);
					boolean found = names != null && Arrays.stream(names).anyMatch(n -> !StringUtils.isEmpty(n) && text.contains(n.trim().toLowerCase(Locale.ROOT)));
					if (!found)
						warn(ImportStatus.GENERIC_INVALID_REFERENCE, row.row, "The string of " + label(row.germplasmId) + " does not mention its parent " + label(parent));
				}
			}
		}
	}

	/** Whether the germplasm is the start or an ancestor of the other (its parents, theirs...) */
	private static boolean isAncestor(Map<Integer, Set<Integer>> tree, Integer germplasm, Integer start)
	{
		Deque<Integer> todo = new ArrayDeque<>();
		Set<Integer> visited = new HashSet<>();
		todo.add(start);
		while (!todo.isEmpty())
		{
			Integer current = todo.poll();
			if (Objects.equals(current, germplasm))
				return true;
			if (!visited.add(current))
				continue;
			Set<Integer> up = tree.get(current);
			if (up != null)
				todo.addAll(up);
		}
		return false;
	}

	@Override
	protected void importFile(ReadableWorkbook wb)
	{
		// Read again: the import may run in another process than the check
		read(wb);
		if (hasImportError())
			return;

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			context.transaction(configuration -> {
				DSLContext tx = DSL.using(configuration);
				Timestamp now = new Timestamp(System.currentTimeMillis());

				datasetId = upload.apply(tx);

				// The pedigree description of the dataset: that of its pedigree, else a new one (its name, description)
				Integer descriptionId = tx.select(PEDIGREES.PEDIGREEDESCRIPTION_ID).from(PEDIGREES).where(PEDIGREES.DATASET_ID.eq(datasetId)).limit(1).fetchOne(PEDIGREES.PEDIGREEDESCRIPTION_ID);
				if (descriptionId == null)
					descriptionId = tx.select(PEDIGREEDEFINITIONS.PEDIGREEDESCRIPTION_ID).from(PEDIGREEDEFINITIONS).where(PEDIGREEDEFINITIONS.DATASET_ID.eq(datasetId)).and(PEDIGREEDEFINITIONS.PEDIGREEDESCRIPTION_ID.isNotNull()).limit(1).fetchOne(PEDIGREEDEFINITIONS.PEDIGREEDESCRIPTION_ID);
				if (descriptionId == null)
				{
					DatasetsRecord dataset = tx.selectFrom(DATASETS).where(DATASETS.ID.eq(datasetId)).fetchOne();
					PedigreedescriptionsRecord description = tx.newRecord(PEDIGREEDESCRIPTIONS);
					description.setName(dataset.getName());
					description.setDescription(dataset.getDescription());
					description.setAuthor(upload.uploader == null ? null : upload.uploader.fullName);
					description.setCreatedOn(now);
					description.store();
					descriptionId = description.getId();
				}

				Set<Integer> germplasm = new HashSet<>();
				List<PedigreesRecord> relations = new ArrayList<>();
				for (ParentRow row : parents)
				{
					if (row.skip)
						continue;
					germplasm.add(row.germplasmId);
					for (String relation : relations(row))
					{
						String[] parts = relation.split("\\|");
						PedigreesRecord p = tx.newRecord(PEDIGREES);
						p.setDatasetId(datasetId);
						p.setGerminatebaseId(row.germplasmId);
						p.setParentId(Integer.parseInt(parts[0]));
						p.setRelationshipType(PedigreesRelationshipType.valueOf(parts[1]));
						p.setRelationshipDescription(row.procedure);
						p.setPedigreedescriptionId(descriptionId);
						p.setCreatedOn(now);
						relations.add(p);
						if (relations.size() == BATCH)
						{
							tx.batchInsert(relations).execute();
							relations.clear();
						}
					}
				}
				if (!relations.isEmpty())
					tx.batchInsert(relations).execute();

				List<PedigreedefinitionsRecord> definitions = new ArrayList<>();
				for (StringRow row : strings)
				{
					if (row.skip)
						continue;
					germplasm.add(row.germplasmId);
					Integer notationId = notationIds.get(row.notation);
					if (notationId == null)
					{
						PedigreenotationsRecord n = tx.newRecord(PEDIGREENOTATIONS);
						n.setName(row.notation);
						n.setDescription(row.notation);
						n.setCreatedOn(now);
						n.store();
						notationId = n.getId();
						notationIds.put(row.notation, notationId);
					}
					PedigreedefinitionsRecord d = tx.newRecord(PEDIGREEDEFINITIONS);
					d.setDatasetId(datasetId);
					d.setGerminatebaseId(row.germplasmId);
					d.setPedigreenotationId(notationId);
					d.setPedigreedescriptionId(descriptionId);
					d.setDefinition(row.definition);
					d.setCreatedOn(now);
					definitions.add(d);
					if (definitions.size() == BATCH)
					{
						tx.batchInsert(definitions).execute();
						definitions.clear();
					}
				}
				if (!definitions.isEmpty())
					tx.batchInsert(definitions).execute();

				importJobStats.setDatasetId(datasetId);
				importJobStats.setGermplasm(germplasm.size());
			});
		}
		catch (Exception e)
		{
			e.printStackTrace();
			datasetId = null;
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
		}
	}

	@Override
	protected void updateFile(ReadableWorkbook wb)
	{
		importFile(wb);
	}

	@Override
	protected void postImport()
	{
		if (hasImportError() || datasetId == null)
			return;

		// The backup of the uploaded file (a data resource), linked to the dataset
		super.postImport();
		Integer fileResourceId = importJobStats.getFileResourceId();
		if (fileResourceId == null)
			return;
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			DatasetfileresourcesRecord link = context.newRecord(DATASETFILERESOURCES);
			link.setDatasetId(datasetId);
			link.setFileresourceId(fileResourceId);
			link.setCreatedOn(new Timestamp(System.currentTimeMillis()));
			link.store();
		}
		catch (SQLException e)
		{
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
		}
	}
}
