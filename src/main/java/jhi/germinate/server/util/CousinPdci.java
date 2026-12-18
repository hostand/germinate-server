package jhi.germinate.server.util;

import jhi.germinate.resource.enums.ServerProperty;
import jhi.germinate.server.Database;
import jhi.germinate.server.database.codegen.enums.DataImportJobsStatus;
import jhi.germinate.server.util.tasks.PDCITask;

import java.sql.Connection;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.logging.*;

import static jhi.germinate.server.database.codegen.tables.DataImportJobs.DATA_IMPORT_JOBS;

/**
 * COUSIN: the PDCI calculated again after the passport data changed: an import done (MCPD, Genesys, pedigree, ...) or
 * a passport edited (its MCPD, attributes, institutions or location, see CousinLastUpdate). A change only asks for it
 * ({@link #request()}); the settings task (every minute, see SettingsDrivenTasks) runs it once no import is waiting or
 * running, so several imports in a row are followed by one calculation, after the last one. A change during the
 * calculation asks for another one. Only while the PDCI is enabled in the settings.
 * Since 2026-12-14 a request also starts it at once in the background (a few seconds later, so the changes of one save
 * make one calculation): one calculation at a time, on its own thread; the settings task stays for an import busy then.
 */
public class CousinPdci
{
	// Asked for and not waited for longer than this: run even if an import still looks busy (one stuck in its state)
	private static final long MAX_WAIT = 60 * 60_000L;

	// When it was first asked for since the last calculation (0: not asked for)
	private static final AtomicLong REQUESTED = new AtomicLong(0);

	// The calculations started at once: one thread, one waiting at most (the next request joins it)
	private static final ScheduledExecutorService RUNNER = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "cousin-pdci");
		t.setDaemon(true);
		return t;
	});
	private static final AtomicBoolean SCHEDULED = new AtomicBoolean(false);
	// The changes of one save (passport, attributes...) gathered into one calculation
	private static final long GATHER_SECONDS = 3;

	/** The PDCI to calculate again: in a few seconds in the background (or by the settings task while an import is busy) */
	public static void request()
	{
		REQUESTED.compareAndSet(0, System.currentTimeMillis());
		if (SCHEDULED.compareAndSet(false, true))
		{
			RUNNER.schedule(() -> {
				// Cleared first: a request during the calculation schedules the next one
				SCHEDULED.set(false);
				try
				{
					runIfRequested();
				}
				catch (Exception e)
				{
					Logger.getLogger("").log(Level.WARNING, "PDCI: the calculation failed", e);
				}
			}, GATHER_SECONDS, TimeUnit.SECONDS);
		}
	}

	/** Run by the settings task: the calculation when it was asked for, the PDCI is on and no import is busy. True when it ran. */
	public static synchronized boolean runIfRequested()
	{
		long requested = REQUESTED.get();
		if (requested == 0 || !PropertyWatcher.getBoolean(ServerProperty.PDCI_ENABLED))
			return false;

		if (System.currentTimeMillis() - requested < MAX_WAIT && importsBusy())
			return false;

		// Cleared first: a change from now on asks for the next one
		REQUESTED.set(0);
		Logger.getLogger("").log(Level.INFO, "PDCI: calculated again after a change of the passport data");
		new PDCITask().run();
		return true;
	}

	// Some import waiting or running (those from Genesys included)
	private static boolean importsBusy()
	{
		try (Connection conn = Database.getConnection())
		{
			return Database.getContext(conn).fetchExists(DATA_IMPORT_JOBS, DATA_IMPORT_JOBS.STATUS.in(DataImportJobsStatus.waiting, DataImportJobsStatus.running));
		}
		catch (Exception e)
		{
			Logger.getLogger("").log(Level.WARNING, "PDCI: the imports could not be checked", e);
			return false;
		}
	}
}
