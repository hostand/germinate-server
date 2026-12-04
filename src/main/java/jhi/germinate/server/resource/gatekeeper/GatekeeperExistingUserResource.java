package jhi.germinate.server.resource.gatekeeper;

import jhi.gatekeeper.client.GatekeeperService;
import jhi.gatekeeper.resource.*;
import jhi.gatekeeper.server.database.tables.pojos.*;
import jhi.germinate.resource.NewUserAccessRequest;
import jhi.germinate.resource.enums.ServerProperty;
import jhi.germinate.server.*;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.io.IOException;
import java.util.*;

/**
 * A user with an account of Gatekeeper asks for access to this Germinate.
 * <p>
 * COUSIN: checked first and answered as JSON ({ reasonPhrase } with the status; the client shows the reason): the fields
 * given (400), the username and password (403, wrong), the access this user may already have to this Germinate (409),
 * then the request to Gatekeeper (its own conflict, e.g. a request already made, passed on). Before, every error was the
 * error page of the server, so the client could not tell why.
 */
@Path("gatekeeper/user/existing")
public class GatekeeperExistingUserResource extends ContextResource
{
	private static final Set<String> KNOWN_REASONS = new HashSet<>(Arrays.asList(
		"BAD_REQUEST_MISSING_FIELDS", "CONFLICT_USER_ALREADY_HAS_ACCESS", "CONFLICT_USER_ALREADY_REQUESTED_ACCESS",
		"CONFLICT_USERNAME_EMAIL_ALREADY_IN_USE", "FORBIDDEN_INVALID_CREDENTIALS", "NOT_FOUND_USER"));

	@POST
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public jakarta.ws.rs.core.Response postGatekeeperExistingUser(NewUserAccessRequest request)
		throws IOException
	{
		if (!PropertyWatcher.getBoolean(ServerProperty.GATEKEEPER_REGISTRATION_ENABLED))
			return error(503, null);

		if (request == null || StringUtils.isEmpty(request.getUsername()) || StringUtils.isEmpty(request.getPassword()))
			return error(400, "BAD_REQUEST_MISSING_FIELDS");

		GatekeeperService service = GatekeeperClient.get();

		// This Germinate in Gatekeeper
		retrofit2.Response<PaginatedResult<List<DatabaseSystems>>> systems = service.getDatabaseSystems(Database.getDatabaseServer(), Database.getDatabaseName(), 0, Integer.MAX_VALUE).execute();
		if (!systems.isSuccessful() || systems.body() == null || CollectionUtils.isEmpty(systems.body().getData()))
			return error(503, null);
		Integer systemId = systems.body().getData().get(0).getId();

		// The account: its username and password (any refusal of Gatekeeper: wrong)
		Users u = new Users();
		u.setUsername(request.getUsername().trim());
		u.setPassword(request.getPassword());
		retrofit2.Response<Token> login = service.postToken(u).execute();
		if (!login.isSuccessful() || login.body() == null)
			return error(403, "FORBIDDEN_INVALID_CREDENTIALS");
		Token token = login.body();

		// Access to this Germinate already (any user type): nothing to ask for
		retrofit2.Response<PaginatedResult<List<ViewUserPermissions>>> permissions = service.getUserPermissions(token.getId(), Database.getDatabaseServer(), Database.getDatabaseName(), 0, Integer.MAX_VALUE).execute();
		if (permissions.isSuccessful() && permissions.body() != null && !CollectionUtils.isEmpty(permissions.body().getData()))
			return error(409, "CONFLICT_USER_ALREADY_HAS_ACCESS");

		// The request (Gatekeeper refuses a second one: its reason passed on)
		NewAccessRequest newRequest = new NewAccessRequest();
		newRequest.setUserId(token.getId());
		newRequest.setDatabaseSystemId(systemId);
		newRequest.setLocale(request.getLocale());
		newRequest.setNeedsApproval((byte) (PropertyWatcher.getBoolean(ServerProperty.GATEKEEPER_REGISTRATION_REQUIRES_APPROVAL) ? 1 : 0));

		retrofit2.Response<Boolean> response = service.addExistingRequest(newRequest).execute();
		if (response.isSuccessful())
			return jakarta.ws.rs.core.Response.ok(Boolean.TRUE.equals(response.body())).build();

		GatekeeperApiError gatekeeperError = GatekeeperClient.parseError(response);
		String reason = gatekeeperError == null ? null : gatekeeperError.getDescription();
		if (reason == null || !KNOWN_REASONS.contains(reason))
			reason = response.code() == 409 ? "CONFLICT_USER_ALREADY_REQUESTED_ACCESS" : null;
		return error(response.code(), reason);
	}

	// An error as JSON: { reasonPhrase } (the reasons of Gatekeeper, translated by the client)
	private static jakarta.ws.rs.core.Response error(int status, String reason)
	{
		Map<String, Object> body = new HashMap<>();
		body.put("code", status);
		if (reason != null)
			body.put("reasonPhrase", reason);
		return jakarta.ws.rs.core.Response.status(status).entity(body).type(MediaType.APPLICATION_JSON).build();
	}
}
