package jhi.germinate.server.resource.gdal;

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.util.*;

/**
 * COUSIN: the GDAL integration (Settings > Advanced > Integrations)
 */
@Path("gdal/integration")
public class CousinGdalResource
{
	/**
	 * The test of the connection with the values of the form (saved or not). Always 200, the outcome in the body (CousinGdal.test).
	 */
	@POST
	@Path("/test")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	@Secured(UserType.ADMIN)
	public Response postTest(TestRequest request)
	{
		return Response.ok(CousinGdal.test(request == null ? null : request.url, request == null ? null : request.token)).build();
	}

	public static class TestRequest
	{
		public String url;
		public String token;
	}
}
