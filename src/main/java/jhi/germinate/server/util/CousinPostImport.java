package jhi.germinate.server.util;

import jhi.germinate.server.*;
import jhi.germinate.server.database.codegen.routines.DatasetMeta;
import jhi.germinate.server.util.importer.CousinImportPermissions;
import org.jooq.DSLContext;

import java.sql.Connection;
import java.util.List;
import java.util.concurrent.*;
import java.util.logging.Logger;

/**
 * COUSIN: the steps after an import, run as soon as it is done: permissions of its user and groups, data resources, FAO WIEWS
 * institutions, PUID, PDCI, the dataset counts (dataset_meta). The importer is another process that marks its job completed
 * itself: the server watches the process it started ({@link #watch}) and runs them when it ends. DatasetImportJobCheckerTask
 * runs them too, every minute (a server restarted during an import). data_import_jobs.cousin_post_import_done: once per job.
 */
public class CousinPostImport
{
	private static final ScheduledExecutorService WATCHER = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "cousin-post-import");
		t.setDaemon(true);
		return t;
	});

	/** How often a running import is looked at (seconds) and for how long at most (hours) */
	private static final int EVERY_SECONDS = 2;
	private static final long MAX_SECONDS = TimeUnit.HOURS.toSeconds(48);

	/**
	 * Watches the process of an import started now: when it ends, the steps after the import.
	 */
	public static void watch(String jobId)
	{
		if (jobId == null)
			return;

		long[] waited = {0};
		ScheduledFuture<?>[] self = new ScheduledFuture<?>[1];
		self[0] = WATCHER.scheduleWithFixedDelay(() -> {
			try
			{
				waited[0] += EVERY_SECONDS;
				if (ApplicationListener.SCHEDULER.isJobFinished(jobId))
				{
					runPending();
					self[0].cancel(false);
				}
				else if (waited[0] > MAX_SECONDS)
				{
					// Left to the checker
					self[0].cancel(false);
				}
			}
			catch (Exception e)
			{
				e.printStackTrace();
				self[0].cancel(false);
			}
		}, EVERY_SECONDS, EVERY_SECONDS, TimeUnit.SECONDS);
	}

	/**
	 * The steps after the import of every completed import whose steps have not run yet. True when any ran.
	 */
	public static synchronized boolean runPending()
	{
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);

			List<Integer> done = context.fetch("SELECT `id` FROM `data_import_jobs` WHERE `status` = 'completed' AND `imported` = 1 AND `cousin_post_import_done` = 0")
										.getValues(0, Integer.class);
			if (done.isEmpty())
				return false;

			for (Integer id : done)
			{
				try
				{
					org.jooq.Record j = context.fetchOne("SELECT `user_id`, `datasetstate_id`, `datatype` FROM `data_import_jobs` WHERE `id` = ?", id);
					// Genotype: the importers of Germinate always end their dataset public; the state chosen given back (before the
					// permissions, which go by it)
					if ("genotype".equals(j.get("datatype", String.class)) && j.get("datasetstate_id") != null)
						context.execute("UPDATE `datasets` SET `dataset_state_id` = ? WHERE `datasettype_id` = 1 AND `id` > (SELECT `cousin_dataset_id_before` FROM `data_import_jobs` WHERE `id` = ?)", j.get("datasetstate_id", Integer.class), id);
					// Its user and its groups get the permission on its datasets when they are not public
					CousinImportPermissions.grant(context, id, j.get("user_id", Integer.class), j.get("datasetstate_id", Integer.class));
					// The institutions of the import completed from FAO WIEWS by their code
					CousinWiewsInstitutions.fillAfterImport(id);
					// Its new datasets: who imported them, their Data Submitter (unless they have one, e.g. the new upload)
					Integer userId = j.get("user_id", Integer.class);
					org.jooq.Record before = context.fetchOne("SELECT `cousin_dataset_id_before` FROM `data_import_jobs` WHERE `id` = ?", id);
					if (userId != null && userId != -1000 && before != null && before.get(0) != null)
					{
						jhi.germinate.server.util.CousinDatasetUpload.Uploader uploader = jhi.germinate.server.resource.importers.CousinImportDatasetResource.uploader(userId);
						java.sql.Timestamp now = new java.sql.Timestamp(System.currentTimeMillis());
						context.fetch("SELECT `id` FROM `datasets` WHERE `id` > ? AND `created_by` = ?", before.get(0, Integer.class), userId)
							   .getValues(0, Integer.class)
							   .forEach(datasetId -> {
								   // The reserved role only for who imported (not typed in the file for someone else)
								   CousinDatasetUpload.stripReservedRoles(context, datasetId, uploader.email);
								   CousinDatasetUpload.linkSubmitter(context, datasetId, uploader, now);
							   });
					}
				}
				catch (Exception e)
				{
					e.printStackTrace();
				}
				context.execute("UPDATE `data_import_jobs` SET `cousin_post_import_done` = 1 WHERE `id` = ?", id);
			}

			// The backups of the imports (their data resources) take the state of their datasets
			CousinFileresources.syncWithDatasets(context);
			// Germplasm without PUID get INSTCODE:GENUS:ACCENUMB
			CousinPuid.fillAll();
			// The PDCI calculated again once no import is busy
			CousinPdci.request();
			// The dataset counts (data points, data objects)
			new DatasetMeta().execute(context.configuration());
			// The new datasets readable by their users at once
			AuthorizationFilter.refreshUserDatasetInfo(true);

			Logger.getLogger("").info("COUSIN: steps after import done for jobs " + done);
			return true;
		}
		catch (Exception e)
		{
			e.printStackTrace();
			return false;
		}
	}
}
