package jhi.germinate.server.util.importer.cli;

import jhi.germinate.server.database.codegen.enums.DataImportJobsDatatype;
import jhi.germinate.server.util.importer.*;
import picocli.CommandLine;

/**
 * COUSIN: the genotype import of an Excel file into the new dataset given on the upload page, in its orientation (-go):
 * "cousin-import genotype-excel".
 */
@CommandLine.Command(name = "genotype-excel", mixinStandardHelpOptions = true)
public class CousinGenotypeExcelImporterCommand extends AbstractTransposableGenotypeImporterCommand
{
	public static final String[] CMD_ARGS = new String[]{"cousin-import", "genotype-excel"};

	@Override
	protected DataImportJobsDatatype getDataImportJobsDatatype()
	{
		return DataImportJobsDatatype.genotype;
	}

	@Override
	protected Class<?> getImporterClass()
	{
		return switch (genotypeOrientation)
		{
			case GENOTYPE_MARKER_BY_GERMPLASM -> CousinGenotypeExcelTransposedImporter.class;
			default -> CousinGenotypeExcelImporter.class;
		};
	}
}
