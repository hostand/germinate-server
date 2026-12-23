package jhi.germinate.server.util.importer.cli;

import picocli.CommandLine;

import java.util.concurrent.Callable;

/**
 * COUSIN: the imports of COUSIN that extend those of Germinate ("cousin-import ..."), beside "import" of the importer of
 * Germinate.
 */
@CommandLine.Command(
		name = "cousin-import",
		subcommands = {
				CousinClimateImporterCommand.class,
				CousinImageImporterCommand.class,
				CousinGroupImporterCommand.class,
				CousinPedigreeImporterCommand.class,
				CousinTrialImporterCommand.class,
				CousinVcfImporterCommand.class,
				CousinGenotypeExcelImporterCommand.class,
				CousinGenotypeFlatImporterCommand.class,
				CousinGenotypeHapmapImporterCommand.class
		},
		mixinStandardHelpOptions = true
)
public class CousinImporterCommand implements Callable<Integer>
{
	@Override
	public Integer call()
	{
		System.out.println("COUSIN imports: climate, image, group");
		return 0;
	}
}
