package jhi.germinate.server.util.importer;

import jhi.germinate.server.Database;
import jhi.germinate.server.database.pojo.ImportStatus;
import jhi.germinate.server.util.CousinDatasetUpload;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import java.io.File;
import java.sql.*;

import static jhi.germinate.server.database.codegen.tables.Datasetlocations.DATASETLOCATIONS;
import static jhi.germinate.server.database.codegen.tables.Datasets.DATASETS;

/**
 * COUSIN: the trial import of Germinate (TraitDataImporter, unchanged) with the dataset given on the upload page
 * (CousinDatasetUpload, as the pedigree import): an existing trials dataset the user can add to, or a new one with its
 * experiment, license and collaborators. Created once the file is checked, then given to the import of Germinate in
 * place of the one of the METADATA sheet: the templates of COUSIN have none, a file of the Germinate template may still
 * have it (the page prefills the dataset and collaborators from it) and is then not used for the dataset. The
 * locations of the file are linked to the dataset (Germinate does it only for a dataset it creates). A file of the legacy
 * template confirmed on the page (upload.legacy): imported as Germinate does (the dataset of its METADATA sheet, the state
 * of the page), a dataset it creates then named "<Title> (Legacy)" (CousinDatasetUpload.legacyName).
 */
public class CousinTraitDataImporter extends TraitDataImporter
{
	private CousinDatasetUpload upload;

	public CousinTraitDataImporter(Integer importJobId)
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
		checkUpload();
	}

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
}
