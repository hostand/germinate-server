package jhi.germinate.server.util.importer.cli;

import jhi.germinate.server.util.importer.CousinClimateDataImporter;
import picocli.CommandLine;

/**
 * COUSIN: the climate import with the constraints of the climates (CousinClimateDataImporter): "cousin-import climate",
 * the options of the climate import of Germinate.
 */
@CommandLine.Command(name = "climate", mixinStandardHelpOptions = true)
public class CousinClimateImporterCommand extends ClimateImporterCommand
{
	public static final String[] CMD_ARGS = new String[]{"cousin-import", "climate"};

	@Override
	protected Class<?> getImporterClass()
	{
		return CousinClimateDataImporter.class;
	}
}
