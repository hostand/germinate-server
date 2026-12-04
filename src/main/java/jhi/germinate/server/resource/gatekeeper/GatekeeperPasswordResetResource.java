package jhi.germinate.server.resource.gatekeeper;

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jhi.gatekeeper.resource.PasswordResetRequest;
import jhi.germinate.resource.enums.*;
import jhi.germinate.server.GatekeeperClient;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * COUSIN: "Forgot password" from the sign in page of Germinate. The request (username, e-mail address, language) goes
 * to Gatekeeper through the address the server uses for it (its internal address in Docker), so the browser never needs
 * the address of Gatekeeper. Gatekeeper sets a new password and e-mails it to the user.
 * <p>
 * The answer is the same whether the user exists or not (no way to find out which usernames exist); a few requests per
 * address per quarter of an hour, then 429.
 */
@Path("gatekeeper/passwordreset")
public class GatekeeperPasswordResetResource extends ContextResource
{
	private static final int  MAX_REQUESTS = 5;
	private static final long WINDOW       = 15 * 60 * 1000L;

	// The times of the recent requests, by address
	private static final Map<String, Deque<Long>> REQUESTS = new ConcurrentHashMap<>();

	@POST
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Boolean postJson(PasswordResetRequest request)
		throws IOException
	{
		if (PropertyWatcher.get(ServerProperty.AUTHENTICATION_MODE, AuthenticationMode.class) == AuthenticationMode.NONE
			|| StringUtils.isEmpty(PropertyWatcher.get(ServerProperty.GATEKEEPER_URL)))
		{
			resp.sendError(Response.Status.SERVICE_UNAVAILABLE.getStatusCode());
			return false;
		}

		if (request == null || StringUtils.isEmpty(request.getUsername()) || StringUtils.isEmpty(request.getEmail()))
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode());
			return false;
		}

		// The address of the browser (behind the proxy: the first one it forwards)
		String forwarded = req.getHeader("X-Forwarded-For");
		String address = !StringUtils.isEmpty(forwarded) ? forwarded.split(",")[0].trim() : req.getRemoteAddr();
		if (tooManyRequests(address))
		{
			resp.sendError(429);
			return false;
		}

		PasswordResetRequest reset = new PasswordResetRequest(request.getUsername().trim(), request.getEmail().trim());
		reset.setLocale(request.getLocale());
		int status = GatekeeperClient.resetPassword(reset);

		// Gatekeeper not reached or failing: said so (nothing was sent)
		if (status < 0 || status >= 500)
		{
			resp.sendError(Response.Status.SERVICE_UNAVAILABLE.getStatusCode());
			return false;
		}

		// Done, or no such user with that e-mail address: the same answer
		return true;
	}

	private static boolean tooManyRequests(String address)
	{
		long now = System.currentTimeMillis();
		Deque<Long> times = REQUESTS.computeIfAbsent(address == null ? "" : address, a -> new ArrayDeque<>());
		synchronized (times)
		{
			while (!times.isEmpty() && now - times.peekFirst() > WINDOW)
				times.pollFirst();
			if (times.size() >= MAX_REQUESTS)
				return true;
			times.addLast(now);
			return false;
		}
	}
}
