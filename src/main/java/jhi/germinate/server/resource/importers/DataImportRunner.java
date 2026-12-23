package jhi.germinate.server.resource.importers;

import jakarta.ws.rs.core.Response;
import jhi.germinate.resource.AsyncExportResult;
import jhi.germinate.resource.enums.*;
import jhi.germinate.server.*;
import jhi.germinate.server.database.codegen.enums.*;
import jhi.germinate.server.database.codegen.tables.records.DataImportJobsRecord;
import jhi.germinate.server.database.pojo.*;
import jhi.germinate.server.resource.ResourceUtils;
import jhi.germinate.server.util.*;
import jhi.germinate.server.util.importer.*;
import jhi.germinate.server.util.importer.cli.*;
import jhi.oddjob.JobInfo;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import java.io.File;
import java.net.URISyntaxException;
import java.sql.*;
import java.util.*;
import java.util.logging.Logger;

import static jhi.germinate.server.database.codegen.tables.DataImportJobs.DATA_IMPORT_JOBS;

/**
 * @author Sebastian Raubach
 */
public class DataImportRunner
{
	public List<AsyncExportResult> importData(String uuid)
			throws GerminateException, SQLException
	{
		DataImportMode mode = PropertyWatcher.get(ServerProperty.DATA_IMPORT_MODE, DataImportMode.class);

		if (mode != DataImportMode.IMPORT)
			throw new GerminateException(Response.Status.SERVICE_UNAVAILABLE);

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			DataImportJobsRecord record = context.selectFrom(DATA_IMPORT_JOBS)
												 .where(DATA_IMPORT_JOBS.UUID.eq(uuid))
												 .and(DATA_IMPORT_JOBS.STATUS.eq(DataImportJobsStatus.completed))
												 .and(DATA_IMPORT_JOBS.IMPORTED.eq(false))
												 // Check that there aren't any ERROR status types in there (all the ones that are there are WARNING).
												 // COUSIN: no ERROR among them. The original compared JSON_CONTAINS (0 or 1) with the number of messages,
												 // so a job with two warnings or more could never be imported (Not Found, nothing shown)
												 .and(DSL.condition("COALESCE(JSON_CONTAINS(" + DATA_IMPORT_JOBS.FEEDBACK.getName() + ", JSON_OBJECT('type', 'ERROR')), 0) = 0"))
												 .fetchAnyInto(DataImportJobsRecord.class);

			if (record == null)
				throw new GerminateException(Response.Status.NOT_FOUND);

			// Replace the whole job details, because jOOQ will only execute the update if the job_config field changed, not fields within the JSON.
			record.setJobConfig(new ImportJobDetails()
					.setBaseFolder(record.getJobConfig().getBaseFolder())
					.setDataFilename(record.getJobConfig().getDataFilename())
					.setTargetDatasetId(record.getJobConfig().getTargetDatasetId())
					.setDataOrientation(record.getJobConfig().getDataOrientation())
					.setDeleteOnFail(record.getJobConfig().getDeleteOnFail())
					.setRunType(RunType.IMPORT));
			record.store();

			String originalFileName = record.getOriginalFilename();
			String extension = importExtension(originalFileName);

			File asyncFolder = ResourceUtils.getFromExternal(null, uuid, "async");

			String[] importerArgs = getImporterClassArgs(record.getDatatype(), extension);
			List<String> args = getArgs(importerArgs, record.getId());

			// COUSIN: the orientation only for an Excel genotype file (the other importers refuse the option)
			if (record.getJobConfig().getDataOrientation() != null && record.getDatatype() == DataImportJobsDatatype.genotype && "xlsx".equals(extension))
			{
				args.add("-go");
				args.add(record.getJobConfig().getDataOrientation().name());
			}

			// COUSIN: the datasets of the import are those created after now (their permissions once it is done)
			CousinImportPermissions.markStart(context, record.getId());

			JobInfo info = ApplicationListener.SCHEDULER.submit("GerminateDataImportJob", "java", args, asyncFolder.getAbsolutePath());

			record.setJobId(info.getId());
			record.setStatus(DataImportJobsStatus.waiting);
			record.setImported(true);
			record.store();

			// COUSIN: the steps after the import (permissions, counts...) as soon as its process ends
			CousinPostImport.watch(info.getId());

			// Return the result
			AsyncExportResult individualResult = new AsyncExportResult();
			individualResult.setUuid(uuid);
			individualResult.setStatus("waiting");

			return Collections.singletonList(individualResult);
		}
		catch (Exception e)
		{
			e.printStackTrace();
			Logger.getLogger("").severe(e.getLocalizedMessage());
		}
		return null;
	}

	public static List<AsyncExportResult> checkData(DataImportJobsDatatype dataType, AuthenticationFilter.UserDetails userDetails, String uuid, File templateFile, String originalFileName, boolean isUpdate, DataOrientation orientation, Integer datasetId, Integer datasetStateId)
			throws GerminateException
	{
		return checkData(dataType, userDetails, uuid, templateFile, originalFileName, isUpdate, orientation, datasetId, datasetStateId, null);
	}

	// COUSIN: userGroupIds: the user groups given the permission on the datasets of the import (not public; see CousinImportPermissions)
	public static List<AsyncExportResult> checkData(DataImportJobsDatatype dataType, AuthenticationFilter.UserDetails userDetails, String uuid, File templateFile, String originalFileName, boolean isUpdate, DataOrientation orientation, Integer datasetId, Integer datasetStateId, List<Integer> userGroupIds)
			throws GerminateException
	{
		if (dataType == null)
			throw new GerminateException(Response.Status.BAD_REQUEST);

		DataImportMode mode = PropertyWatcher.get(ServerProperty.DATA_IMPORT_MODE, DataImportMode.class);

		if (mode == DataImportMode.NONE)
			throw new GerminateException(Response.Status.SERVICE_UNAVAILABLE);

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			String extension = importExtension(originalFileName);

			ImportJobDetails details = new ImportJobDetails()
					.setBaseFolder(PropertyWatcher.get(ServerProperty.DATA_DIRECTORY_EXTERNAL))
					.setDataFilename(templateFile.getName())
					.setDeleteOnFail(true)
					.setTargetDatasetId(datasetId)
					.setDataOrientation(orientation)
					.setRunType(RunType.CHECK);

			// Store the job information in the database
			DataImportJobsRecord dbJob = context.newRecord(DATA_IMPORT_JOBS);
			dbJob.setUuid(uuid);
			dbJob.setJobId("N/A");
			dbJob.setCreatedOn(new Timestamp(System.currentTimeMillis()));
			dbJob.setDatatype(dataType);
			dbJob.setOriginalFilename(originalFileName);
			dbJob.setIsUpdate(isUpdate);
			dbJob.setDatasetstateId(datasetStateId);
			dbJob.setStatus(DataImportJobsStatus.waiting);
			dbJob.setJobConfig(details);
			if (userDetails.getId() != -1000)
				dbJob.setUserId(userDetails.getId());
			dbJob.store();
			CousinImportPermissions.storeUserGroups(context, dbJob.getId(), userGroupIds);
			// COUSIN: an import by an administrator (e.g. groups: an administrator adds members to any group): marked in
			// the folder of the job, read by the importer (another process, without the user type)
			if (userDetails.isAtLeast(UserType.ADMIN))
				new File(templateFile.getParentFile(), CousinGroupImporter.ADMIN_MARKER).createNewFile();

			String[] importerArgs = getImporterClassArgs(dataType, extension);
			List<String> args = getArgs(importerArgs, dbJob.getId());

			// COUSIN: the orientation only for an Excel genotype file (the other importers refuse the option)
			if (orientation != null && dataType == DataImportJobsDatatype.genotype && "xlsx".equals(extension))
			{
				args.add("-go");
				args.add(orientation.name());
			}

			JobInfo info = ApplicationListener.SCHEDULER.submit("GerminateDataImportJob", "java", args, templateFile.getParentFile().getAbsolutePath());

			// Update the job id
			dbJob.setJobId(info.getId());
			dbJob.store();

			// Return the result
			AsyncExportResult individualResult = new AsyncExportResult();
			individualResult.setUuid(uuid);
			individualResult.setStatus("waiting");

			return Collections.singletonList(individualResult);
		}
		catch (Exception e)
		{
			e.printStackTrace();
			throw new GerminateException(Response.Status.INTERNAL_SERVER_ERROR);
		}
	}

	/**
	 * COUSIN: the extension that chooses the importer, in lower case; a HapMap file named .hmp.txt (its usual name) is
	 * "hapmap", not a flat text file; a .vcf.gz is "vcf"
	 */
	public static String importExtension(String originalFileName)
	{
		String name = originalFileName == null ? "" : originalFileName.toLowerCase(java.util.Locale.ROOT);
		if (name.endsWith(".hmp.txt"))
			return "hapmap";
		// A gzipped VCF
		if (name.endsWith(".vcf.gz"))
			return "vcf";
		return name.substring(name.lastIndexOf(".") + 1);
	}

	public static String[] getImporterClassArgs(DataImportJobsDatatype dataType, String extension)
			throws GerminateException
	{
		switch (dataType)
		{
			case mcpd:
				return McpdImporterCommand.CMD_ARGS;
			case trial:
				// COUSIN: the dataset given on the page (CousinTraitDataImporter)
				return CousinTrialImporterCommand.CMD_ARGS;
			case genotype:
				// COUSIN: every genotype file into the new dataset given on the page (CousinGenotypeUpload)
				if (Objects.equals(extension, "xlsx"))
					return CousinGenotypeExcelImporterCommand.CMD_ARGS;
				else if (Objects.equals(extension, "txt"))
					return CousinGenotypeFlatImporterCommand.CMD_ARGS;
				else if (Objects.equals(extension, "hapmap"))
					return CousinGenotypeHapmapImporterCommand.CMD_ARGS;
				// COUSIN: a VCF file, read as the genotype templates are (CousinVcfGenotypeImporter)
				else if ("vcf".equals(extension))
					return CousinVcfImporterCommand.CMD_ARGS;
				// COUSIN: any other file refused (it would otherwise fall into the pedigree import below)
				throw new GerminateException(Response.Status.BAD_REQUEST);
			case pedigree:
				// COUSIN: the dataset given on the page, the template of COUSIN (PARENTS, STRINGS) and that of Germinate
				return CousinPedigreeImporterCommand.CMD_ARGS;
			case groups:
				// COUSIN: the template of COUSIN (GROUPS, MEMBERS) and that of Germinate
				return CousinGroupImporterCommand.CMD_ARGS;
			case climate:
				// COUSIN: the climate import with the constraints of the climates
				return CousinClimateImporterCommand.CMD_ARGS;
			case images:
				// COUSIN: images of germplasm, traits, climates and groups
				return CousinImageImporterCommand.CMD_ARGS;
			case shapefile:
				return ShapefileImporterCommand.CMD_ARGS;
			case geotiff:
				return GeotiffImporterCommand.CMD_ARGS;
			default:
				throw new GerminateException(Response.Status.NOT_IMPLEMENTED);
				// TODO: Others
		}
	}

	public static List<String> getArgs(String[] importerClassArgs, Integer jobDbId)
			throws URISyntaxException
	{
		File libFolder = ResourceUtils.getLibFolder();
		String filename = "germinate-" + DataImportRunner.class.getPackage().getImplementationVersion() + ".jar";
		File germinateJar = new File(libFolder, filename);
		List<String> args = new ArrayList<>();
		// Select Germinate jar
		args.add("-jar");
		args.add(germinateJar.getAbsolutePath());
		// Add the command selection for the importer
		for (String importerClassArg : importerClassArgs)
			args.add(importerClassArg);
		// Add database parameters
		args.add("-dbserver");
		args.add(StringUtils.orEmptyQuotes( PropertyWatcher.get(ServerProperty.DATABASE_SERVER)));
		args.add("-dbname");
		args.add(StringUtils.orEmptyQuotes( PropertyWatcher.get(ServerProperty.DATABASE_NAME)));
		args.add("-dbport");
		args.add(StringUtils.orEmptyQuotes( PropertyWatcher.get(ServerProperty.DATABASE_PORT)));
		args.add("-dbuser");
		args.add(StringUtils.orEmptyQuotes( PropertyWatcher.get(ServerProperty.DATABASE_USERNAME)));
		args.add("-dbpass");
		args.add(StringUtils.orEmptyQuotes( PropertyWatcher.get(ServerProperty.DATABASE_PASSWORD)));
		// Add the id
		args.add("-jid");
		args.add(jobDbId.toString());
		// This is an existing db job
		args.add("--existing-import-job");

		return args;
	}
}
