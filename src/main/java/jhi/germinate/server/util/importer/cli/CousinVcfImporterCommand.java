package jhi.germinate.server.util.importer.cli;

import jhi.germinate.server.database.codegen.enums.DataImportJobsDatatype;
import jhi.germinate.server.util.importer.CousinVcfGenotypeImporter;
import picocli.CommandLine;

/**
 * COUSIN: the genotype import of a VCF file (CousinVcfGenotypeImporter): "cousin-import vcf" (no orientation: a marker
 * per row).
 */
@CommandLine.Command(name = "vcf", mixinStandardHelpOptions = true)
public class CousinVcfImporterCommand extends AbstractImporterCommand
{
	public static final String[] CMD_ARGS = new String[]{"cousin-import", "vcf"};

	@Override
	protected DataImportJobsDatatype getDataImportJobsDatatype()
	{
		return DataImportJobsDatatype.genotype;
	}

	@Override
	protected Class<?> getImporterClass()
	{
		return CousinVcfGenotypeImporter.class;
	}
}
