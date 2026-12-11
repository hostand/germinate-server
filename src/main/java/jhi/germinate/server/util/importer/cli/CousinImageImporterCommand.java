package jhi.germinate.server.util.importer.cli;

import jhi.germinate.server.util.importer.CousinImageImporter;
import picocli.CommandLine;

/**
 * COUSIN: the image import for germplasm, traits, climates and groups (CousinImageImporter): "cousin-import image", the
 * options of the image import of Germinate.
 */
@CommandLine.Command(name = "image", mixinStandardHelpOptions = true)
public class CousinImageImporterCommand extends ImageImporterCommand
{
	public static final String[] CMD_ARGS = new String[]{"cousin-import", "image"};

	@Override
	protected Class<?> getImporterClass()
	{
		return CousinImageImporter.class;
	}
}
