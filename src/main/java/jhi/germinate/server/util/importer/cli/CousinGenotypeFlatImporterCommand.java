package jhi.germinate.server.util.importer.cli;

import jhi.germinate.server.database.codegen.enums.DataImportJobsDatatype;
import jhi.germinate.server.util.importer.CousinGenotypeFlatFileImporter;
import picocli.CommandLine;

/**
 * COUSIN: the genotype import of a flat text file into the new dataset given on the upload page (CousinGenotypeFlatFileImporter):
 * "cousin-import genotype-flat".
 */
@CommandLine.Command(name = "genotype-flat", mixinStandardHelpOptions = true)
public class CousinGenotypeFlatImporterCommand extends AbstractImporterCommand
{
	public static final String[] CMD_ARGS = new String[]{"cousin-import", "genotype-flat"};

	@Override
	protected DataImportJobsDatatype getDataImportJobsDatatype()
	{
		return DataImportJobsDatatype.genotype;
	}

	@Override
	protected Class<?> getImporterClass()
	{
		return CousinGenotypeFlatFileImporter.class;
	}
}
