package jhi.germinate.server.util.tasks;

import jhi.germinate.resource.enums.ServerProperty;
import jhi.germinate.server.util.PropertyWatcher;
import org.apache.commons.io.FileUtils;

import java.io.*;
import java.util.logging.*;

/**
 * @author Sebastian Raubach
 */
public class TempFolderCleanupTask implements Runnable
{
	@Override
	public void run()
	{
		Long keepFilesFor = PropertyWatcher.getLong(ServerProperty.FILES_DELETE_AFTER_HOURS_TEMP);

		if (!getFolder().isDirectory() || keepFilesFor == null)
		{
			Logger.getLogger("").log(Level.SEVERE, "No temp deletion deadline set! Aborting TempFolderCleanupTask.");
			return;
		}

		Logger.getLogger("").log(Level.INFO, "Running TempFolderCleanupTask");
		clean(keepFilesFor, false);
	}

	/**
	 * COUSIN: the temporary folder of this Germinate (in the temporary folder of Java, named after the database)
	 */
	public static File getFolder()
	{
		return new File(System.getProperty("java.io.tmpdir"), PropertyWatcher.get(ServerProperty.DATABASE_NAME));
	}

	/**
	 * Deletes the files of the temporary folder not modified for the given hours (0: all of them)
	 *
	 * @param keepFilesFor   The hours the files are kept
	 * @param includeFolders COUSIN: the subfolders as well (emptying the folder from the backup page)
	 */
	public static void clean(long keepFilesFor, boolean includeFolders)
	{
		File[] files = getFolder().listFiles();

		if (files == null)
			return;

		long now = System.currentTimeMillis();
		for (File f : files)
		{
			if (!includeFolders && !f.isFile())
				continue;
			if (keepFilesFor > 0 && (now - f.lastModified()) <= (keepFilesFor * 60 * 60 * 1000))
				continue;

			try
			{
				FileUtils.forceDelete(f);
			}
			catch (IOException e)
			{
				Logger.getLogger("").log(Level.WARNING, "Could not delete temporary file: " + f.getName());
			}
		}
	}
}
