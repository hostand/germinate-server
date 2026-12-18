package jhi.germinate.server.util;

import jhi.germinate.server.Database;
import org.jooq.DSLContext;

import java.sql.*;
import java.util.logging.*;

/**
 * COUSIN: the default PUID of a germplasm. INSTCODE, GENUS and ACCENUMB identify a germplasm; when it has no PUID it
 * gets "INSTCODE:GENUS:ACCENUMB" in upper case (only when all three are known; a PUID given is never changed).
 * GENUS: the MCPD one, else the genus of its taxonomy; ACCENUMB: the MCPD one, else the germplasm name.
 * Run after an import (DatasetImportJobCheckerTask), an edit (CousinGermplasmEdit, GermplasmInstitutionResource) and by
 * the migration V4.26.12.08.100 for the germplasm there were.
 */
public class CousinPuid
{
	private static final String UPDATE = "UPDATE `mcpd` m"
		+ " JOIN `germinatebase` g ON g.`id` = m.`germinatebase_id`"
		+ " LEFT JOIN `taxonomies` t ON t.`id` = g.`taxonomy_id`"
		+ " SET m.`puid` = UPPER(CONCAT(TRIM(m.`instcode`), ':', TRIM(COALESCE(NULLIF(TRIM(m.`genus`), ''), t.`genus`)), ':', TRIM(COALESCE(NULLIF(TRIM(m.`accenumb`), ''), g.`name`))))"
		+ " WHERE (m.`puid` IS NULL OR TRIM(m.`puid`) = '')"
		+ " AND NULLIF(TRIM(m.`instcode`), '') IS NOT NULL"
		+ " AND NULLIF(TRIM(COALESCE(NULLIF(TRIM(m.`genus`), ''), t.`genus`)), '') IS NOT NULL"
		+ " AND NULLIF(TRIM(COALESCE(NULLIF(TRIM(m.`accenumb`), ''), g.`name`)), '') IS NOT NULL";

	private static final String CLEAR_DEFAULT = "UPDATE `mcpd` m"
		+ " JOIN `germinatebase` g ON g.`id` = m.`germinatebase_id`"
		+ " LEFT JOIN `taxonomies` t ON t.`id` = g.`taxonomy_id`"
		+ " SET m.`puid` = NULL"
		+ " WHERE m.`germinatebase_id` = ?"
		+ " AND UPPER(TRIM(m.`puid`)) = UPPER(CONCAT(TRIM(m.`instcode`), ':', TRIM(COALESCE(NULLIF(TRIM(m.`genus`), ''), t.`genus`)), ':', TRIM(COALESCE(NULLIF(TRIM(m.`accenumb`), ''), g.`name`))))";

	/**
	 * Clears the PUID of a germplasm when it is the default one, before its INSTCODE changes (fill then makes the new
	 * one). Any other PUID (a DOI, ...) stays.
	 */
	public static int clearDefault(DSLContext context, int germplasmId)
	{
		return context.execute(CLEAR_DEFAULT, germplasmId);
	}

	/** The default PUID of one germplasm (germplasmId) or of all of them (null). Returns the number set. */
	public static int fill(DSLContext context, Integer germplasmId)
	{
		if (germplasmId == null)
			return context.execute(UPDATE);
		else
			return context.execute(UPDATE + " AND m.`germinatebase_id` = ?", germplasmId);
	}

	/** All of them, with its own connection; failures only logged */
	public static void fillAll()
	{
		try (Connection conn = Database.getConnection())
		{
			int count = fill(Database.getContext(conn), null);
			if (count > 0)
				Logger.getLogger("").log(Level.INFO, "COUSIN: default PUID set for " + count + " germplasm");
		}
		catch (Exception e)
		{
			Logger.getLogger("").log(Level.WARNING, "COUSIN: default PUID not set: " + e.getMessage());
		}
	}
}
