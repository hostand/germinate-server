package jhi.germinate.server.util.importer;

import jhi.germinate.server.database.pojo.ImportStatus;
import jhi.germinate.server.util.CousinDatasetUpload;
import org.dhatim.fastexcel.reader.ReadableWorkbook;

import java.sql.SQLException;

/**
 * COUSIN: the genotype import of an Excel file (GenotypeExcelTransposedImporter, unchanged) into the new dataset given on the
 * upload page (CousinGenotypeUpload), the map named after it, the new markers of the marker type given on the page. A legacy Excel file confirmed on the page (upload.legacy):
 * imported as Germinate does (the dataset of its METADATA sheet, the state of the page), a dataset it creates then named
 * "<Title> (Legacy)".
 */
public class CousinGenotypeExcelTransposedImporter extends GenotypeExcelTransposedImporter
{
	private CousinDatasetUpload upload;

	public CousinGenotypeExcelTransposedImporter(Integer importJobId)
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
	protected void checkFile(ReadableWorkbook wb)
	{
		super.checkFile(wb);
		checkUpload();
	}

	private boolean checkUpload()
	{
		boolean ok = true;
		for (String problem : CousinGenotypeUpload.problems(upload, true, true))
		{
			addImportResult(ImportStatus.GENERIC_INVALID_REFERENCE, -1, problem);
			ok = false;
		}
		return ok;
	}

	@Override
	protected void importFile(ReadableWorkbook wb)
	{
		// Checked again: the import may run in another process than the check
		if (!checkUpload())
			return;

		try
		{
			if (upload.legacy)
			{
				Integer lastId = CousinGenotypeUpload.lastDatasetId();
				super.importFile(wb);
				CousinGenotypeUpload.nameLegacy(lastId, dataset);
				return;
			}

			// The dataset given to the import of Germinate in place of the one of a METADATA sheet
			dataset = CousinGenotypeUpload.create(upload);
			datasetId = dataset.getId();
			int[] before = CousinGenotypeUpload.mark();
			super.importFile(wb);
			CousinGenotypeUpload.finish(before, dataset, upload.markerType);
		}
		catch (SQLException e)
		{
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
		}
	}

	@Override
	protected void updateFile(ReadableWorkbook wb)
	{
		importFile(wb);
	}
}
