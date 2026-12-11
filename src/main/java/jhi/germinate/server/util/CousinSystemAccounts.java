package jhi.germinate.server.util;

import jhi.gatekeeper.server.database.tables.pojos.ViewUserDetails;
import jhi.germinate.resource.enums.ServerProperty;

import java.util.*;
import java.util.stream.Collectors;

/**
 * COUSIN: the accounts that are not people, left out of the user lists (adding users to a user group or a permission,
 * the members of Registered Users):
 * - the service account Germinate talks to Gatekeeper with (gatekeeper.username in config.properties);
 * - the initial account of Gatekeeper, "admin".
 * They keep working as before (sign in, Gatekeeper calls): only the lists leave them out.
 */
public class CousinSystemAccounts
{
	public static final String GATEKEEPER_ADMIN = "admin";

	public static boolean isSystemAccount(ViewUserDetails user)
	{
		if (user == null || user.getUsername() == null)
			return false;

		String username = user.getUsername().trim();
		String service = PropertyWatcher.get(ServerProperty.GATEKEEPER_USERNAME);

		return GATEKEEPER_ADMIN.equalsIgnoreCase(username) || (service != null && service.trim().equalsIgnoreCase(username));
	}

	public static <T extends ViewUserDetails> List<T> withoutSystemAccounts(Collection<T> users)
	{
		return users.stream().filter(u -> !isSystemAccount(u)).collect(Collectors.toList());
	}
}
