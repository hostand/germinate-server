package jhi.germinate.server;

import jakarta.annotation.Priority;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.*;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.Provider;
import jhi.germinate.resource.enums.ServerProperty;
import jhi.germinate.server.util.PropertyWatcher;

/**
 * COUSIN: the BrAPI endpoints are always loaded (Germinate); while BrAPI is disabled in the settings, their calls are
 * answered "not found", as if they did not exist. Read at each call: switching BrAPI on or off needs no restart.
 */
@Provider
@PreMatching
@Priority(Priorities.AUTHENTICATION - 100)
public class BrapiToggleFilter implements ContainerRequestFilter
{
	@Override
	public void filter(ContainerRequestContext requestContext)
	{
		String path = requestContext.getUriInfo().getPath();
		if (path != null && (path.startsWith("brapi/") || path.startsWith("/brapi/") || path.equals("brapi")) && !PropertyWatcher.getBoolean(ServerProperty.BRAPI_ENABLED))
			requestContext.abortWith(Response.status(Response.Status.NOT_FOUND).build());
	}
}
