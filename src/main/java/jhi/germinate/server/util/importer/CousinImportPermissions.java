package jhi.germinate.server.util.importer;

import com.google.gson.Gson;
import jhi.germinate.server.AuthorizationFilter;
import org.jooq.*;

import java.util.*;
import java.util.logging.*;

import static jhi.germinate.server.database.codegen.tables.Datasetpermissions.DATASETPERMISSIONS;
import static jhi.germinate.server.database.codegen.tables.Datasets.DATASETS;

/**
 * COUSIN: the datasets created by an import that are not public, so that they are not visible to the administrators
 * only: their creator (datasets.created_by) is the user who imported; private ones: that user and the user groups given
 * with the import get the permission on them; hidden ones: only their creator sees them (no permissions). The datasets of the import: those created after the highest dataset id of when it started
 * (data_import_jobs.cousin_dataset_id_before), in the state of the import. The groups: data_import_jobs.cousin_usergroup_ids
 * (JSON array of ids). See the migration V4.26.12.01.100.
 */
public class CousinImportPermissions
{
	private static final int STATE_PUBLIC = 1;
	private static final int STATE_HIDDEN = 3;

	/**
	 * The user groups given with an import (upload of the file to check): kept with the job
	 */
	public static void storeUserGroups(DSLContext context, Integer jobId, List<Integer> userGroupIds)
	{
		if (jobId == null || userGroupIds == null || userGroupIds.isEmpty())
			return;

		List<Integer> ids = userGroupIds.stream().filter(Objects::nonNull).distinct().toList();
		if (!ids.isEmpty())
			context.execute("UPDATE `data_import_jobs` SET `cousin_usergroup_ids` = CAST(? AS JSON) WHERE `id` = ?", new Gson().toJson(ids), jobId);
	}

	/**
	 * The import starts: the highest dataset id now (its datasets are those after it)
	 */
	public static void markStart(DSLContext context, Integer jobId)
	{
		if (jobId != null)
			context.execute("UPDATE `data_import_jobs` SET `cousin_dataset_id_before` = (SELECT COALESCE(MAX(`id`), 0) FROM `datasets`) WHERE `id` = ?", jobId);
	}

	/**
	 * The import is done: the permissions of its user and of its groups on its datasets (not public ones only)
	 */
	public static void grant(DSLContext context, Integer jobId, Integer userId, Integer datasetStateId)
	{
		if (jobId == null || datasetStateId == null)
			return;

		try
		{
			org.jooq.Record job = context.fetchOne("SELECT `cousin_dataset_id_before` AS `before`, `cousin_usergroup_ids` AS `groups` FROM `data_import_jobs` WHERE `id` = ?", jobId);
			if (job == null || job.get("before") == null)
				return;

			int before = ((Number) job.get("before")).intValue();
			List<Integer> datasetIds = context.fetch("SELECT `id` FROM `datasets` WHERE `id` > ? AND `dataset_state_id` = ?", before, datasetStateId)
											  .getValues(0, Integer.class);
			if (datasetIds.isEmpty())
				return;

			boolean validUser = userId != null && userId != -1000;

			// Their creator: the user who imported (the importer does not set it)
			if (validUser)
			{
				context.update(DATASETS).set(DATASETS.CREATED_BY, userId)
					   .where(DATASETS.ID.in(datasetIds))
					   .and(DATASETS.CREATED_BY.isNull())
					   .execute();
			}

			// Public: everybody sees them, only their creator is kept (editing: creator and administrators)
			if (datasetStateId == STATE_PUBLIC)
				return;

			// Hidden: only their creator (and the administrators) see them, permissions do not count
			if (datasetStateId == STATE_HIDDEN)
			{
				Logger.getLogger("").log(Level.INFO, "Import job " + jobId + ": hidden datasets " + datasetIds + " created by user " + userId);
				AuthorizationFilter.refreshUserDatasetInfo(true);
				return;
			}

			List<Integer> groupIds = new ArrayList<>();
			Object groups = job.get("groups");
			if (groups != null)
			{
				Integer[] parsed = new Gson().fromJson(groups.toString(), Integer[].class);
				if (parsed != null)
					groupIds.addAll(Arrays.stream(parsed).filter(Objects::nonNull).toList());
			}

			for (Integer datasetId : datasetIds)
			{
				// The user who imported (none: an import of the system, e.g. without authentication)
				if (validUser && !context.fetchExists(DATASETPERMISSIONS, DATASETPERMISSIONS.DATASET_ID.eq(datasetId).and(DATASETPERMISSIONS.USER_ID.eq(userId))))
					context.insertInto(DATASETPERMISSIONS, DATASETPERMISSIONS.USER_ID, DATASETPERMISSIONS.DATASET_ID).values(userId, datasetId).execute();

				// The groups given with the import
				for (Integer groupId : groupIds)
				{
					if (!context.fetchExists(DATASETPERMISSIONS, DATASETPERMISSIONS.DATASET_ID.eq(datasetId).and(DATASETPERMISSIONS.GROUP_ID.eq(groupId))))
						context.insertInto(DATASETPERMISSIONS, DATASETPERMISSIONS.GROUP_ID, DATASETPERMISSIONS.DATASET_ID).values(groupId, datasetId).execute();
				}
			}

			Logger.getLogger("").log(Level.INFO, "Import job " + jobId + ": permissions on datasets " + datasetIds + " (user " + userId + ", groups " + groupIds + ")");

			// The datasets each user can see, again
			AuthorizationFilter.refreshUserDatasetInfo(true);
		}
		catch (Exception e)
		{
			Logger.getLogger("").log(Level.SEVERE, "Import job " + jobId + ": the permissions of its datasets failed", e);
		}
	}
}
