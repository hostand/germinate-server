package jhi.germinate.server.util.tasks;

import jhi.germinate.resource.enums.ServerProperty;
import jhi.germinate.server.resource.settings.SettingsResource;
import jhi.germinate.server.util.*;

import java.util.logging.*;

/**
 * COUSIN: the background tasks that depend on the settings, checked every minute against the settings of that moment
 * (the server reads config.properties again a second after it is saved): a change in the Settings page is used at once,
 * without a restart. Before, each was scheduled once at start with the settings read then.
 * <ul>
 * <li>PDCI: every 4 hours while enabled (at once when switched on), and after the passport data changed (CousinPdci)</li>
 * <li>Hidden pages autodiscovery: every hour while enabled (at once when switched on; switched off: none hidden by it)</li>
 * <li>Gatekeeper users: every 5 minutes while a Gatekeeper URL is set</li>
 * <li>Async and temp folders cleanup: every "delete after hours" hours while set</li>
 * <li>Database backup: every "backup every days" days while set (the first one that many days after start)</li>
 * </ul>
 * The tasks run one after the other in this thread (as before, in the single thread of the background scheduler).
 */
public class SettingsDrivenTasks implements Runnable
{
	private static final long MINUTE = 60_000L;
	private static final long HOUR   = 60 * MINUTE;

	private final long started = System.currentTimeMillis();

	private Long    pdciLast         = null;
	private boolean pdciWasOn        = false;
	private Long    autodiscoverLast = null;
	private boolean autodiscoverOn   = false;
	private Long    gatekeeperLast   = null;
	private Long    asyncLast        = null;
	private Long    tempLast         = null;
	private Long    backupLast       = null;

	@Override
	public void run()
	{
		long now = System.currentTimeMillis();

		// PDCI
		boolean pdci = PropertyWatcher.getBoolean(ServerProperty.PDCI_ENABLED);
		if (pdci && (!pdciWasOn || due(pdciLast, now, 4 * HOUR)))
			pdciLast = runTask(new PDCITask(), now);
		else if (pdci)
			runTask(CousinPdci::runIfRequested, now);
		pdciWasOn = pdci;

		// Hidden pages autodiscovery
		boolean autodiscover = PropertyWatcher.getBoolean(ServerProperty.HIDDEN_PAGES_AUTODISCOVER);
		if (autodiscover && (!autodiscoverOn || due(autodiscoverLast, now, HOUR)))
			autodiscoverLast = runTask(new HiddenPagesAutodiscoverTask(), now);
		else if (!autodiscover && autodiscoverOn)
			SettingsResource.AUTO_DISCOVERY_HIDDEN_PAGES = null;
		autodiscoverOn = autodiscover;

		// Gatekeeper users (every 5 minutes; the first check a minute after start, as before)
		String gatekeeper = PropertyWatcher.get(ServerProperty.GATEKEEPER_URL);
		if (gatekeeper != null && !gatekeeper.isBlank() && due(gatekeeperLast, now, 5 * MINUTE))
			gatekeeperLast = runTask(new GatekeeperUserUpdaterTask(), now);

		// The cleanups of the async and temp folders
		Long asyncHours = PropertyWatcher.getLong(ServerProperty.FILES_DELETE_AFTER_HOURS_ASYNC);
		if (asyncHours != null && asyncHours > 0 && due(asyncLast, now, asyncHours * HOUR))
			asyncLast = runTask(new AsyncFolderCleanupTask(), now);
		Long tempHours = PropertyWatcher.getLong(ServerProperty.FILES_DELETE_AFTER_HOURS_TEMP);
		if (tempHours != null && tempHours > 0 && due(tempLast, now, tempHours * HOUR))
			tempLast = runTask(new TempFolderCleanupTask(), now);

		// The database backup: counted from the last one (from the start before the first one)
		Integer backupDays = PropertyWatcher.getInteger(ServerProperty.DATABASE_BACKUP_EVERY_DAYS);
		if (backupDays != null && backupDays > 0 && due(backupLast == null ? started : backupLast, now, backupDays * 24 * HOUR))
			backupLast = runTask(new DatabaseBackupTask(), now);
	}

	private static boolean due(Long last, long now, long every)
	{
		return last == null || now - last >= every;
	}

	// A task run here; any error logged (the other tasks still run, now and at the next minute)
	private static Long runTask(Runnable task, long now)
	{
		try
		{
			task.run();
		}
		catch (Exception e)
		{
			Logger.getLogger("").log(Level.SEVERE, "SettingsDrivenTasks: " + task.getClass().getSimpleName() + " failed", e);
		}
		return now;
	}
}
