package jhi.germinate.server.util.importer;

import jhi.germinate.server.database.codegen.tables.records.DatasetsRecord;
import jhi.germinate.server.database.pojo.ImportStatus;
import jhi.germinate.server.util.CousinDatasetUpload;

import java.io.BufferedReader;
import java.lang.reflect.Field;
import java.sql.SQLException;

/**
 * COUSIN: the genotype import of a HapMap file (GenotypeHapmapImporter, unchanged) into the new dataset given on the
 * upload page (CousinGenotypeUpload). The HapMap import has no way to be given a dataset: its own (private) is set
 * before it runs; its map (named after the file) is then named after the dataset.
 */
public class CousinGenotypeHapmapImporter extends GenotypeHapmapImporter
{
	private CousinDatasetUpload upload;

	public CousinGenotypeHapmapImporter(Integer importJobId)
	{
		super(importJobId);
	}

	@Override
	protected void prepare()
	{
		super.prepare();
		if (upload == null)
			upload = CousinGenotypeUpload.read(getInputFile());
	}

	@Override
	protected void checkFile(BufferedReader br)
	{
		super.checkFile(br);
		checkUpload();
	}

	private boolean checkUpload()
	{
		boolean ok = true;
		for (String problem : CousinGenotypeUpload.problems(upload, false, false))
		{
			addImportResult(ImportStatus.GENERIC_INVALID_REFERENCE, -1, problem);
			ok = false;
		}
		return ok;
	}

	@Override
	protected void importFile(BufferedReader br)
	{
		// Checked again: the import may run in another process than the check
		if (!checkUpload())
			return;

		DatasetsRecord dataset;
		int[] before;
		try
		{
			dataset = CousinGenotypeUpload.create(upload);
			before = CousinGenotypeUpload.mark();
			Field field = GenotypeHapmapImporter.class.getDeclaredField("dataset");
			field.setAccessible(true);
			field.set(this, dataset);
		}
		catch (SQLException | ReflectiveOperationException e)
		{
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
			return;
		}

		super.importFile(br);

		try
		{
			CousinGenotypeUpload.finish(before, dataset, null);
		}
		catch (SQLException e)
		{
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
		}
	}

	@Override
	protected void updateFile(BufferedReader br)
	{
		importFile(br);
	}
}
