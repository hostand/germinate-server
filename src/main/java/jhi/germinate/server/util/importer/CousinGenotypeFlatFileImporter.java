package jhi.germinate.server.util.importer;

import jhi.germinate.server.database.codegen.tables.records.DatasetsRecord;
import jhi.germinate.server.database.pojo.ImportStatus;
import jhi.germinate.server.util.CousinDatasetUpload;

import java.io.BufferedReader;
import java.sql.SQLException;

/**
 * COUSIN: the genotype import of a flat text file (GenotypeFlatFileImporter, unchanged) into the new dataset given on the
 * upload page (CousinGenotypeUpload): the # dataset header of the file is not used, the map is named after the dataset,
 * the new markers of the marker type given on the page (not that of the # markerType header).
 */
public class CousinGenotypeFlatFileImporter extends GenotypeFlatFileImporter
{
	private CousinDatasetUpload upload;

	public CousinGenotypeFlatFileImporter(Integer importJobId)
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
		for (String problem : CousinGenotypeUpload.problems(upload, false, withMarkerType()))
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
		}
		catch (SQLException e)
		{
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
			return;
		}

		setDataset(dataset);
		super.importFile(br);

		try
		{
			CousinGenotypeUpload.finish(before, dataset, withMarkerType() ? upload.markerType : null);
		}
		catch (SQLException e)
		{
			addImportResult(ImportStatus.GENERIC_IO_ERROR, -1, e.getMessage());
		}
	}

	/** The marker type given on the page is required and given to the new markers (VCF: no, SNP) */
	protected boolean withMarkerType()
	{
		return true;
	}

	@Override
	protected void updateFile(BufferedReader br)
	{
		importFile(br);
	}
}
