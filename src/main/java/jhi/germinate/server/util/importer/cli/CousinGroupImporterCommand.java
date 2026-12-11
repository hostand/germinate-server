package jhi.germinate.server.util.importer.cli;

import jhi.germinate.server.util.importer.CousinGroupImporter;
import picocli.CommandLine;

/**
 * COUSIN: the group import with the template of COUSIN (GROUPS and MEMBERS) and that of Germinate
 * (CousinGroupImporter): "cousin-import group", the options of the group import of Germinate.
 */
@CommandLine.Command(name = "group", mixinStandardHelpOptions = true)
public class CousinGroupImporterCommand extends GroupImporterCommand
{
	public static final String[] CMD_ARGS = new String[]{"cousin-import", "group"};

	@Override
	protected Class<?> getImporterClass()
	{
		return CousinGroupImporter.class;
	}
}
