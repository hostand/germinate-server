package jhi.germinate.server.util.importer.cli;

import jhi.germinate.server.database.codegen.enums.DataImportJobsDatatype;
import jhi.germinate.server.util.importer.CousinGenotypeHapmapImporter;
import picocli.CommandLine;

/**
 * COUSIN: the genotype import of a HapMap file into the new dataset given on the upload page (CousinGenotypeHapmapImporter):
 * "cousin-import genotype-hapmap".
 */
@CommandLine.Command(name = "genotype-hapmap", mixinStandardHelpOptions = true)
public class CousinGenotypeHapmapImporterCommand extends AbstractImporterCommand
{
	public static final String[] CMD_ARGS = new String[]{"cousin-import", "genotype-hapmap"};

	@Override
	protected DataImportJobsDatatype getDataImportJobsDatatype()
	{
		return DataImportJobsDatatype.genotype;
	}

	@Override
	protected Class<?> getImporterClass()
	{
		return CousinGenotypeHapmapImporter.class;
	}
}
