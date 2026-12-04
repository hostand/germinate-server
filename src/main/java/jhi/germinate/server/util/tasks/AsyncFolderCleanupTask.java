package jhi.germinate.server.util.tasks;

import jhi.germinate.resource.enums.ServerProperty;
import jhi.germinate.server.Database;
import jhi.germinate.server.database.codegen.enums.*;
import jhi.germinate.server.util.PropertyWatcher;
import org.apache.commons.io.FileUtils;
import org.jooq.DSLContext;

import java.io.*;
import java.sql.*;
import java.util.*;
import java.util.logging.*;

import static jhi.germinate.server.database.codegen.tables.DataExportJobs.DATA_EXPORT_JOBS;
import static jhi.germinate.server.database.codegen.tables.DataImportJobs.DATA_IMPORT_JOBS;

/**
 * COUSIN: the files of the asynchronous jobs (exports and imports, a folder per job in "async" of the data directory)
 * deleted once older than the hours of the settings, whatever their status (before: only the failed jobs, the ones
 * removed from the list and the orphaned folders). The jobs still waiting or running are kept. A job whose files are
 * deleted is taken out of the list of its user (its download would fail).
 *
 * @author Sebastian Raubach
 */
public class AsyncFolderCleanupTask implements Runnable
{
	@Override
	public void run()
	{
		Long keepFilesFor = PropertyWatcher.getLong(ServerProperty.FILES_DELETE_AFTER_HOURS_ASYNC);

		if (keepFilesFor == null)
		{
			Logger.getLogger("").log(Level.SEVERE, "No async deletion deadline set! Aborting AsyncFolderCleanupTask.");
			return;
		}

		Logger.getLogger("").log(Level.INFO, "Running AsyncFolderCleanupTask");
		clean(keepFilesFor);
	}

	/**
	 * Deletes the folders of the async jobs not modified for the given hours (0: all of them), except the ones of the jobs
	 * waiting or running.
	 *
	 * @param keepFilesFor The hours the files are kept
	 */
	public static void clean(long keepFilesFor)
	{
		File asyncFolder = new File(PropertyWatcher.get(ServerProperty.DATA_DIRECTORY_EXTERNAL), "async");

		if (!asyncFolder.exists() || !asyncFolder.isDirectory())
			return;

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			// The jobs still at work: their folders stay
			Set<String> active = new HashSet<>();
			context.selectFrom(DATA_EXPORT_JOBS)
				   .where(DATA_EXPORT_JOBS.STATUS.in(DataExportJobsStatus.waiting, DataExportJobsStatus.running))
				   .forEach(j -> active.add(j.getUuid()));
			context.selectFrom(DATA_IMPORT_JOBS)
				   .where(DATA_IMPORT_JOBS.STATUS.in(DataImportJobsStatus.waiting, DataImportJobsStatus.running))
				   .forEach(j -> active.add(j.getUuid()));

			File[] folders = asyncFolder.listFiles();
			if (folders == null)
				return;

			List<String> deleted = new ArrayList<>();
			long now = System.currentTimeMillis();
			for (File folder : folders)
			{
				if (active.contains(folder.getName()))
					continue;

				Long timestamp = getLastModified(folder);
				if (keepFilesFor > 0 && timestamp != null && (now - timestamp) <= (keepFilesFor * 60 * 60 * 1000))
					continue;

				try
				{
					FileUtils.forceDelete(folder);
					deleted.add(folder.getName());
					Logger.getLogger("").log(Level.INFO, "Deleted async folder: " + folder.getName());
				}
				catch (IOException e)
				{
					e.printStackTrace();
				}
			}

			// Their jobs out of the lists of their users
			if (!deleted.isEmpty())
			{
				context.update(DATA_EXPORT_JOBS).set(DATA_EXPORT_JOBS.VISIBILITY, false).where(DATA_EXPORT_JOBS.UUID.in(deleted)).execute();
				context.update(DATA_IMPORT_JOBS).set(DATA_IMPORT_JOBS.VISIBILITY, false).where(DATA_IMPORT_JOBS.UUID.in(deleted)).execute();
			}
		}
		catch (SQLException e)
		{
			e.printStackTrace();
		}
	}

	// The latest modification of a folder or of its files (a file: its own)
	private static Long getLastModified(File folder)
	{
		if (folder == null)
			return null;

		long result = folder.lastModified();
		File[] files = folder.listFiles();

		if (files != null)
		{
			return Arrays.stream(files)
						 .mapToLong(File::lastModified)
						 .max()
						 .orElse(result);
		}
		else
		{
			return result;
		}
	}
}
