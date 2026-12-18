package jhi.germinate.server.util.importer.cli;

import jhi.germinate.server.util.importer.CousinPedigreeImporter;
import picocli.CommandLine;

/**
 * COUSIN: the pedigree import with the template of COUSIN (PARENTS, STRINGS) and that of Germinate, the dataset given
 * on the upload page (CousinPedigreeImporter): "cousin-import pedigree", the options of the pedigree import of Germinate.
 */
@CommandLine.Command(name = "pedigree", mixinStandardHelpOptions = true)
public class CousinPedigreeImporterCommand extends PedigreeImporterCommand
{
	public static final String[] CMD_ARGS = new String[]{"cousin-import", "pedigree"};

	@Override
	protected Class<?> getImporterClass()
	{
		return CousinPedigreeImporter.class;
	}
}
