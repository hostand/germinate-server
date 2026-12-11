package jhi.germinate.server.util;

import jhi.germinate.resource.enums.ServerProperty;
import org.jooq.tools.StringUtils;

/**
 * COUSIN: the Genesys integration (Settings > Advanced > Integrations).
 * <p>
 * The address of the API is genesys.url (shared with the ordering of material of Germinate, which also needs its own
 * OAuth client); the settings page fills the public Genesys API in when none is saved, the same default here.
 */
public class CousinGenesys
{
	public static final String DEFAULT_API_URL = "https://api.genesys-pgr.org";

	/**
	 * The address of the Genesys API, without a slash at the end
	 */
	public static String apiUrl()
	{
		String url = PropertyWatcher.get(ServerProperty.GENESYS_URL);

		if (StringUtils.isEmpty(url) || StringUtils.isEmpty(url.trim()))
			return DEFAULT_API_URL;

		return url.trim().replaceAll("/+$", "");
	}

	/**
	 * Whether the integration is switched on and has a token
	 */
	public static boolean isEnabled()
	{
		return PropertyWatcher.getBoolean(ServerProperty.GENESYS_ENABLED) && !StringUtils.isEmpty(PropertyWatcher.get(ServerProperty.GENESYS_API_TOKEN));
	}

	/**
	 * The value of the Authorization header (the API token scheme, not Bearer)
	 */
	public static String authorization()
	{
		return "API-Token " + PropertyWatcher.get(ServerProperty.GENESYS_API_TOKEN);
	}
}
