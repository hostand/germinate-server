package jhi.germinate.server.resource.genesys;

import jakarta.servlet.http.*;
import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.*;
import jhi.germinate.server.Database;
import jhi.germinate.server.util.*;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.jooq.tools.StringUtils;

import java.net.URI;
import java.sql.Connection;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/**
 * COUSIN: the Genesys integration (Settings > Advanced > Integrations)
 */
@Path("genesys/integration")
public class CousinGenesysResource
{
	/**
	 * The test of the connection with the values of the form (saved or not): one accession asked to the API.
	 * Always 200, the outcome in the body: success, the status of Genesys and a reason
	 * (invalidUrl, unauthorized, notFound, unreachable, error).
	 */
	@POST
	@Path("/test")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	@Secured(UserType.ADMIN)
	public Response postTest(TestRequest request)
	{
		Map<String, Object> result = new HashMap<>();
		result.put("success", false);

		String url = request == null || request.url == null ? null : request.url.trim().replaceAll("/+$", "");
		String token = request == null || request.token == null ? null : request.token.trim();

		if (StringUtils.isEmpty(url) || !url.matches("(?i)^https?://[^\\s/?#]+\\.[^\\s/?#]+(:\\d+)?(/[^\\s]*)?$") || StringUtils.isEmpty(token))
		{
			result.put("reason", "invalidUrl");
			return Response.ok(result).build();
		}

		try
		{
			HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();
			HttpRequest req = HttpRequest.newBuilder(URI.create(url + "/api/v2/acn/query?p=0&l=1&select=uuid"))
										 .timeout(Duration.ofSeconds(20))
										 .header("Authorization", "API-Token " + token)
										 .header("Content-Type", "application/json")
										 .header("Accept", "application/json")
										 .POST(HttpRequest.BodyPublishers.ofString("{}"))
										 .build();
			HttpResponse<String> response = client.send(req, HttpResponse.BodyHandlers.ofString());
			int status = response.statusCode();
			result.put("status", status);

			if (status == 200 && response.body() != null && response.body().contains("\"content\""))
				result.put("success", true);
			else if (status == 401 || status == 403)
				result.put("reason", "unauthorized");
			else if (status == 404 || status == 200)
				result.put("reason", "notFound");
			else
				result.put("reason", "error");
		}
		catch (InterruptedException e)
		{
			Thread.currentThread().interrupt();
			result.put("reason", "unreachable");
		}
		catch (Exception e)
		{
			result.put("reason", "unreachable");
		}

		return Response.ok(result).build();
	}

	/**
	 * The passport of the germplasm in Genesys, found by its triplet (INSTCODE + GENUS + ACCENUMB), read only: the columns
	 * of the MCPD template and the additional attributes, only values that pass the rules of the MCPD import
	 * (CousinGenesysPassport). The source of a future import of MCPD from Genesys straight into the database.
	 * <p>
	 * The Genesys token: the caller's own in the header X-Genesys-Token, always used when given. Without it, the token of
	 * the settings, only for the Germinate web app itself (its session: the HttpOnly "token" cookie of the login, the same
	 * as the Bearer token); any other client of the API (scripts, other systems) has to send its own Genesys token.
	 * <p>
	 * 503: the integration off (or, for the web app, no token in the settings); 403 {reason: genesysTokenRequired}: a
	 * client outside Germinate without its token; 404: no germplasm; 502: Genesys failed (its status in the body).
	 */
	@GET
	@Path("/germplasm/{germplasmId}")
	@Produces(MediaType.APPLICATION_JSON)
	@Secured(UserType.DATA_CURATOR)
	public Response getGermplasm(@PathParam("germplasmId") Integer germplasmId, @Context HttpServletRequest req)
	{
		Response refused = refuse(req);
		if (refused != null)
			return refused;
		String token = token(req);

		try (Connection conn = Database.getConnection())
		{
			return Response.ok(CousinGenesysPassport.lookUp(Database.getContext(conn), germplasmId, token)).build();
		}
		catch (CousinGenesysPassport.NotFoundException e)
		{
			return Response.status(Response.Status.NOT_FOUND).build();
		}
		catch (CousinGenesysPassport.GenesysException e)
		{
			return Response.status(Response.Status.BAD_GATEWAY).entity(Map.of("genesysStatus", e.status)).build();
		}
		catch (Exception e)
		{
			return Response.serverError().build();
		}
	}

	/**
	 * Whether the germplasm was imported from Genesys { imported }: then it isn't improved from it (one edited with the
	 * data of Genesys is not imported: it can be updated again).
	 */
	@GET
	@Path("/germplasm/{germplasmId}/source")
	@Produces(MediaType.APPLICATION_JSON)
	@Secured(UserType.DATA_CURATOR)
	public Response getGermplasmSource(@PathParam("germplasmId") Integer germplasmId)
	{
		try (Connection conn = Database.getConnection())
		{
			return Response.ok(Map.of("imported", CousinGenesysPassport.isImported(Database.getContext(conn), germplasmId))).build();
		}
		catch (Exception e)
		{
			e.printStackTrace();
			return Response.serverError().build();
		}
	}

	/**
	 * The GENESYS_* attributes of the germplasm, edited with the data of Genesys (passport edit, "Improve data"): { uuid }
	 * of the accession, whose values are asked to Genesys again. 409: imported from Genesys, or not the accession of its
	 * triplet; the token as getGermplasm.
	 */
	@POST
	@Path("/germplasm/{germplasmId}/attributes")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	@Secured(UserType.DATA_CURATOR)
	public Response postGermplasmAttributes(@PathParam("germplasmId") Integer germplasmId, Map<String, Object> request, @Context HttpServletRequest req)
	{
		Response refused = refuse(req);
		if (refused != null)
			return refused;
		Object uuid = request == null ? null : request.get("uuid");
		if (germplasmId == null || !(uuid instanceof String) || !((String) uuid).trim().matches("[0-9a-fA-F-]{36}"))
			return Response.status(Response.Status.BAD_REQUEST).build();

		try (Connection conn = Database.getConnection())
		{
			boolean saved = CousinGenesysPassport.saveAttributes(Database.getContext(conn), germplasmId, ((String) uuid).trim(), token(req));
			return saved ? Response.ok(Map.of("saved", true)).build() : Response.status(Response.Status.CONFLICT).build();
		}
		catch (CousinGenesysPassport.NotFoundException | CousinGermplasmEdit.NotFoundException e)
		{
			return Response.status(Response.Status.NOT_FOUND).build();
		}
		catch (CousinGenesysPassport.GenesysException e)
		{
			return Response.status(Response.Status.BAD_GATEWAY).entity(Map.of("genesysStatus", e.status)).build();
		}
		catch (Exception e)
		{
			e.printStackTrace();
			return Response.serverError().build();
		}
	}

	/**
	 * The images of a Genesys accession added to the germplasm (passport edit, "Include images"): { uuid } of the accession.
	 * Those already brought from Genesys for the germplasm are left out. 200 { images: number added }; the token as getGermplasm.
	 */
	@POST
	@Path("/germplasm/{germplasmId}/images")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	@Secured(UserType.DATA_CURATOR)
	public Response postGermplasmImages(@PathParam("germplasmId") Integer germplasmId, Map<String, Object> request, @Context HttpServletRequest req)
	{
		Response refused = refuse(req);
		if (refused != null)
			return refused;
		Object uuid = request == null ? null : request.get("uuid");
		if (germplasmId == null || !(uuid instanceof String) || ((String) uuid).isBlank())
			return Response.status(Response.Status.BAD_REQUEST).build();

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			if (!context.fetchExists(DSL.table("germinatebase"), DSL.field("id").eq(germplasmId)))
				return Response.status(Response.Status.NOT_FOUND).build();
			int added = CousinGenesysImages.addToGermplasm(context, germplasmId, ((String) uuid).trim(), token(req));
			return Response.ok(Map.of("images", added)).build();
		}
		catch (CousinGenesysPassport.GenesysException e)
		{
			return Response.status(Response.Status.BAD_GATEWAY).entity(Map.of("genesysStatus", e.status)).build();
		}
		catch (Exception e)
		{
			e.printStackTrace();
			return Response.serverError().build();
		}
	}

	/**
	 * Whether the Search page offers "Genesys" (the integration on with a token); the token is never sent
	 */
	@GET
	@Path("/status")
	@Produces(MediaType.APPLICATION_JSON)
	@Secured(UserType.DATA_CURATOR)
	public Response getStatus()
	{
		return Response.ok(Map.of("enabled", CousinGenesys.isEnabled())).build();
	}

	/**
	 * The search of accessions in Genesys (CousinGenesysSearch): a page { count, data, genesysTotal, truncated, controls }.
	 * The token as getGermplasm. 400 {message}: the search is incomplete.
	 */
	@POST
	@Path("/search")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	@Secured(UserType.DATA_CURATOR)
	public Response postSearch(CousinGenesysSearch.Request request, @Context HttpServletRequest req)
	{
		Response refused = refuse(req);
		if (refused != null)
			return refused;

		try (Connection conn = Database.getConnection())
		{
			return Response.ok(CousinGenesysSearch.search(Database.getContext(conn), request, token(req))).build();
		}
		catch (CousinGenesysSearch.InvalidException e)
		{
			return Response.status(Response.Status.BAD_REQUEST).entity(Map.of("message", e.getMessage())).build();
		}
		catch (CousinGenesysPassport.GenesysException e)
		{
			return Response.status(Response.Status.BAD_GATEWAY).entity(Map.of("genesysStatus", e.status)).build();
		}
		catch (Exception e)
		{
			return Response.serverError().build();
		}
	}

	/** The UUIDs of all the accessions of the search (select all), at most CousinGenesysSearch.MAX_CANDIDATES */
	@POST
	@Path("/search/ids")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	@Secured(UserType.DATA_CURATOR)
	public Response postSearchIds(CousinGenesysSearch.Request request, @Context HttpServletRequest req)
	{
		Response refused = refuse(req);
		if (refused != null)
			return refused;

		try (Connection conn = Database.getConnection())
		{
			return Response.ok(CousinGenesysSearch.ids(Database.getContext(conn), request, token(req))).build();
		}
		catch (CousinGenesysSearch.InvalidException e)
		{
			return Response.status(Response.Status.BAD_REQUEST).entity(Map.of("message", e.getMessage())).build();
		}
		catch (CousinGenesysPassport.GenesysException e)
		{
			return Response.status(Response.Status.BAD_GATEWAY).entity(Map.of("genesysStatus", e.status)).build();
		}
		catch (Exception e)
		{
			return Response.serverError().build();
		}
	}

	/**
	 * The selected accessions of a search made germplasm of Germinate (CousinGenesysImport), an asynchronous import job:
	 * at most CousinGenesysImport.MAX_ACCESSIONS, all or none, added to a germplasm group of the user (groupId; null:
	 * none). 200 { uuid, total } of the job (the import jobs of the user: import/template); 400 { message } no accession
	 * or too many; 403 the group isn't one the user made.
	 */
	@POST
	@Path("/import")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	@Secured(UserType.DATA_CURATOR)
	public Response postImport(CousinGenesysImport.Request request, @Context HttpServletRequest req, @Context SecurityContext securityContext)
	{
		Response refused = refuse(req);
		if (refused != null)
			return refused;

		jhi.germinate.server.AuthenticationFilter.UserDetails userDetails = (jhi.germinate.server.AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();
		try (Connection conn = Database.getConnection())
		{
			return Response.ok(CousinGenesysImport.start(Database.getContext(conn), request, token(req), userDetails.getId())).build();
		}
		catch (CousinGenesysImport.InvalidException e)
		{
			return Response.status(Response.Status.BAD_REQUEST).entity(Map.of("message", e.getMessage())).build();
		}
		catch (CousinGenesysImport.ForbiddenException e)
		{
			return Response.status(Response.Status.FORBIDDEN).entity(Map.of("reason", "groupNotAllowed")).build();
		}
		catch (Exception e)
		{
			e.printStackTrace();
			return Response.serverError().build();
		}
	}

	/** The germplasm made by an import job of the user (their ids, to show them): 404 no such job or nothing imported */
	@GET
	@Path("/import/{jobUuid}/germplasm")
	@Produces(MediaType.APPLICATION_JSON)
	@Secured(UserType.DATA_CURATOR)
	public Response getImportGermplasm(@PathParam("jobUuid") String jobUuid, @Context SecurityContext securityContext)
	{
		jhi.germinate.server.AuthenticationFilter.UserDetails userDetails = (jhi.germinate.server.AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();
		try (Connection conn = Database.getConnection())
		{
			List<Integer> ids = CousinGenesysImport.importedIds(Database.getContext(conn), jobUuid, userDetails.getId());
			return ids == null ? Response.status(Response.Status.NOT_FOUND).build() : Response.ok(ids).build();
		}
		catch (Exception e)
		{
			e.printStackTrace();
			return Response.serverError().build();
		}
	}

	public static final String GENESYS_TOKEN_HEADER = "X-Genesys-Token";

	/**
	 * Null when the request may go on: the integration on; a token of its own (X-Genesys-Token) or the web app (the token
	 * of the settings). 503 off (or no token in the settings for the web app), 403 {reason: genesysTokenRequired}.
	 */
	private static Response refuse(HttpServletRequest req)
	{
		if (!PropertyWatcher.getBoolean(ServerProperty.GENESYS_ENABLED))
			return Response.status(Response.Status.SERVICE_UNAVAILABLE).build();
		if (ownToken(req) != null)
			return null;
		if (!isWebApp(req))
			return Response.status(Response.Status.FORBIDDEN).entity(Map.of("reason", "genesysTokenRequired", "header", GENESYS_TOKEN_HEADER)).build();
		if (!CousinGenesys.isEnabled())
			return Response.status(Response.Status.SERVICE_UNAVAILABLE).build();
		return null;
	}

	/** The token to call Genesys with (after refuse): the caller's own, else the one of the settings */
	private static String token(HttpServletRequest req)
	{
		String own = ownToken(req);
		return own != null ? own : PropertyWatcher.get(ServerProperty.GENESYS_API_TOKEN);
	}

	private static String ownToken(HttpServletRequest req)
	{
		String token = req.getHeader(GENESYS_TOKEN_HEADER);
		token = token == null ? null : token.trim();
		return StringUtils.isEmpty(token) ? null : token;
	}

	/** A request of the Germinate web app: its login cookie (HttpOnly, never readable by scripts) is the Bearer token */
	private static boolean isWebApp(HttpServletRequest req)
	{
		String authorization = req.getHeader("Authorization");
		if (authorization == null || !authorization.startsWith("Bearer "))
			return false;
		String bearer = authorization.substring("Bearer ".length()).trim();
		if (bearer.isEmpty() || req.getCookies() == null)
			return false;
		for (jakarta.servlet.http.Cookie cookie : req.getCookies())
		{
			if ("token".equals(cookie.getName()) && bearer.equals(cookie.getValue()))
				return true;
		}
		return false;
	}

	public static class TestRequest
	{
		public String url;
		public String token;
	}
}
