package jhi.germinate.server;

import jakarta.annotation.Priority;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.*;
import jakarta.ws.rs.core.*;
import jakarta.ws.rs.ext.Provider;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.resource.enums.ServerProperty;
import jhi.germinate.server.util.PropertyWatcher;

import java.util.List;

/**
 * COUSIN: maintenance. While it is enabled in the settings, every request of anybody who is not a logged-in administrator
 * is answered 503 (service unavailable), except what the maintenance page and the login need: the settings, the login
 * (token), the Gatekeeper registration and the template images (logo). Read at each request: switching maintenance on or
 * off needs no restart. Runs after the authentication filter (the user of the request is known then).
 */
@Provider
@Priority(Priorities.AUTHENTICATION + 10)
public class MaintenanceFilter implements ContainerRequestFilter
{
	// The paths (relative to the API) still open during maintenance
	private static final List<String> OPEN = List.of("settings", "token", "gatekeeper", "image/src", "setup/check");

	@Override
	public void filter(ContainerRequestContext requestContext)
	{
		if (!PropertyWatcher.getBoolean(ServerProperty.MAINTENANCE_ENABLED))
			return;

		String path = requestContext.getUriInfo().getPath();
		if (path == null)
			path = "";
		while (path.startsWith("/"))
			path = path.substring(1);
		for (String open : OPEN)
		{
			if (path.equals(open) || path.startsWith(open + "/") || path.startsWith(open + "-"))
				return;
		}

		// Administrators keep everything
		AuthenticationFilter.UserDetails user = (AuthenticationFilter.UserDetails) requestContext.getSecurityContext().getUserPrincipal();
		if (user != null && user.isAtLeast(UserType.ADMIN))
			return;

		requestContext.abortWith(Response.status(Response.Status.SERVICE_UNAVAILABLE)
										 .entity("maintenance")
										 .type(MediaType.TEXT_PLAIN)
										 .build());
	}
}
