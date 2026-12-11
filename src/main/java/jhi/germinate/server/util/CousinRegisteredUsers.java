package jhi.germinate.server.util;

import jhi.germinate.resource.ViewUserDetailsType;
import jhi.germinate.server.*;
import jhi.germinate.server.database.codegen.tables.records.UsergroupsRecord;
import org.jooq.*;
import org.jooq.impl.DSL;

import java.sql.*;
import java.util.*;
import java.util.stream.Collectors;

import static jhi.germinate.server.database.codegen.tables.Usergroups.USERGROUPS;

/**
 * COUSIN: the preset user group "Registered Users", always id 0 (not the auto increment): everybody with an account in
 * this Germinate. Its members are not stored (usergroupmembers): any signed-in user (not the anonymous one, id -1000)
 * belongs to it, so users created or deleted in Gatekeeper are in or out at once. A dataset or data resource that is
 * private with a permission for this group is for signed-in users only. Created at start (Database), it cannot be
 * renamed, deleted or given members; no other group can take its name.
 */
public class CousinRegisteredUsers
{
	public static final int    ID          = 0;
	public static final String NAME        = "Registered Users";
	public static final String DESCRIPTION = "Everybody with a user account";

	/**
	 * Makes sure the group is there with id 0 (at start): a group of that name with another id (created before the id
	 * was fixed) takes id 0, its permissions following (foreign keys ON UPDATE CASCADE); otherwise it is inserted with
	 * id 0, which MySQL keeps only with NO_AUTO_VALUE_ON_ZERO (set for this insert, then put back).
	 */
	public static void ensure(DSLContext context)
	{
		if (context.fetchExists(USERGROUPS, USERGROUPS.ID.eq(ID)))
		{
			context.update(USERGROUPS).set(USERGROUPS.NAME, NAME)
				   .where(USERGROUPS.ID.eq(ID)).and(USERGROUPS.NAME.ne(NAME))
				   .execute();
			return;
		}

		Integer existing = context.select(USERGROUPS.ID).from(USERGROUPS).where(USERGROUPS.NAME.eq(NAME)).limit(1).fetchOne(USERGROUPS.ID);
		if (existing != null)
		{
			context.update(USERGROUPS).set(USERGROUPS.ID, ID).where(USERGROUPS.ID.eq(existing)).execute();
			return;
		}

		String sqlMode = context.fetchOne("SELECT @@SESSION.sql_mode").get(0, String.class);
		try
		{
			context.execute("SET SESSION sql_mode = CONCAT_WS(',', NULLIF(@@SESSION.sql_mode, ''), 'NO_AUTO_VALUE_ON_ZERO')");
			Timestamp now = new Timestamp(System.currentTimeMillis());
			context.insertInto(USERGROUPS, USERGROUPS.ID, USERGROUPS.NAME, USERGROUPS.DESCRIPTION, USERGROUPS.CREATED_ON, USERGROUPS.UPDATED_ON)
				   .values(ID, NAME, DESCRIPTION, now, now)
				   .execute();
		}
		finally
		{
			context.execute("SET SESSION sql_mode = ?", sqlMode == null ? "" : sqlMode);
		}
	}

	public static boolean isPreset(DSLContext context, Integer usergroupId)
	{
		return usergroupId != null && usergroupId == ID;
	}

	public static boolean isPresetName(String name)
	{
		return name != null && NAME.equalsIgnoreCase(name.trim());
	}

	/**
	 * The condition of the group id field (a permission's group) that gives this user access through the preset group:
	 * false for the anonymous user
	 */
	public static Condition grants(Field<Integer> groupId, AuthenticationFilter.UserDetails user)
	{
		if (user == null || user.getId() == null || user.getId() == -1000)
			return DSL.falseCondition();

		return groupId.eq(ID);
	}

	/**
	 * The members: the users with access to this Germinate in Gatekeeper (asked again), suspended ones left out (their
	 * only permission here is "Suspended User": no user type, they cannot sign in), and the accounts that are not people
	 */
	public static List<ViewUserDetailsType> getMembers()
	{
		GatekeeperClient.getUsersFromGatekeeper();

		return GatekeeperClient.getUsers()
							   .stream()
							   .filter(u -> u.getUserType() != null && u.getUserType() != jhi.germinate.resource.enums.UserType.UNKNOWN)
							   // nor the accounts that are not people (CousinSystemAccounts)
							   .filter(u -> !CousinSystemAccounts.isSystemAccount(u))
							   .sorted(java.util.Comparator.comparing((ViewUserDetailsType u) -> Optional.ofNullable(u.getFullName()).orElse(""), String.CASE_INSENSITIVE_ORDER))
							   .collect(Collectors.toList());
	}
}
