package jhi.germinate.server.util;

import jhi.germinate.server.*;
import org.jooq.DSLContext;

import java.sql.*;
import java.time.LocalDate;
import java.util.logging.*;

/**
 * COUSIN: once a day (the first check after midnight), the embargo of datasets (CousinDatasetEmbargo) starting or
 * ending: the datasets each user can see and the state of the data resources linked to datasets made again.
 */
public class CousinEmbargoDayTask implements Runnable
{
	private static LocalDate lastDay = LocalDate.now();

	@Override
	public void run()
	{
		LocalDate today = LocalDate.now();
		if (today.equals(lastDay))
			return;
		lastDay = today;

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			CousinFileresources.syncWithDatasets(context);
			AuthorizationFilter.refreshUserDatasetInfo(true);
		}
		catch (Exception e)
		{
			Logger.getLogger("").log(Level.WARNING, "COUSIN: embargo day update failed: " + e.getMessage());
		}
	}
}
