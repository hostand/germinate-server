package jhi.germinate.server.util.importer.cli;

import jhi.germinate.server.util.importer.CousinTraitDataImporter;
import picocli.CommandLine;

/**
 * COUSIN: the trial import with the dataset given on the upload page (CousinTraitDataImporter): "cousin-import trial",
 * the options of the trial import of Germinate.
 */
@CommandLine.Command(name = "trial", mixinStandardHelpOptions = true)
public class CousinTrialImporterCommand extends TrialImporterCommand
{
	public static final String[] CMD_ARGS = new String[]{"cousin-import", "trial"};

	@Override
	protected Class<?> getImporterClass()
	{
		return CousinTraitDataImporter.class;
	}
}
