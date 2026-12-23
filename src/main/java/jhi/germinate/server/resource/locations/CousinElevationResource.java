package jhi.germinate.server.resource.locations;

import com.google.gson.*;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.*;
import jhi.germinate.server.util.*;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/**
 * COUSIN: the elevation of a point of a map (Pick on map of a template location, the new location of a germplasm), from
 * the Elevation API of Open-Meteo (Copernicus DEM, about 90 m; Settings > Advanced > Plugins, openmeteo.elevation.enabled).
 * The answers kept (the last 1000 points, to 5 decimals). GET location/elevation?latitude=&longitude= -> { elevation }
 * (metres; left out when none). 409 { error: DISABLED } when off, 400 { error: COORDINATES_INVALID }, 502 { error:
 * UNAVAILABLE } when it does not answer (gone: switched off, see CousinExternalService).
 */
@Path("location/elevation")
@Secured(UserType.DATA_CURATOR)
public class CousinElevationResource
{
	private static final String URL        = "https://api.open-meteo.com/v1/elevation";
	private static final String USER_AGENT = "Germinate-COUSIN/4.9 (elevation of map points)";
	private static final int    CACHE_SIZE = 1000;

	private static final Map<String, Map<String, Object>> CACHE = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true)
	{
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Map<String, Object>> eldest)
		{
			return size() > CACHE_SIZE;
		}
	});

	@GET
	@Produces(MediaType.APPLICATION_JSON)
	public Response get(@QueryParam("latitude") Double latitude, @QueryParam("longitude") Double longitude)
	{
		if (!PropertyWatcher.getBoolean(ServerProperty.OPEN_METEO_ELEVATION_ENABLED))
			return Response.status(Response.Status.CONFLICT).entity(Map.of("error", "DISABLED")).build();
		if (latitude == null || longitude == null || Math.abs(latitude) > 90 || Math.abs(longitude) > 180)
			return Response.status(Response.Status.BAD_REQUEST).entity(Map.of("error", "COORDINATES_INVALID")).build();

		String key = String.format(Locale.ROOT, "%.5f,%.5f", latitude, longitude);
		Map<String, Object> cached = CACHE.get(key);
		if (cached != null)
			return Response.ok(cached).build();

		try
		{
			HttpRequest request = HttpRequest.newBuilder(URI.create(String.format(Locale.ROOT, "%s?latitude=%.6f&longitude=%.6f", URL, latitude, longitude)))
											 .timeout(Duration.ofSeconds(10))
											 .header("User-Agent", USER_AGENT)
											 .GET()
											 .build();
			HttpResponse<String> response = CousinExternalService.CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
			CousinExternalService.checkStatus(response.statusCode());

			// { "elevation": [ 38.0 ] }: anything else, the service changed
			JsonElement parsed;
			try
			{
				parsed = JsonParser.parseString(response.body());
			}
			catch (JsonParseException e)
			{
				throw new CousinExternalService.GoneException("FORMAT", "");
			}
			if (!parsed.isJsonObject() || !parsed.getAsJsonObject().has("elevation") || !parsed.getAsJsonObject().get("elevation").isJsonArray())
				throw new CousinExternalService.GoneException("FORMAT", "");
			JsonArray values = parsed.getAsJsonObject().getAsJsonArray("elevation");

			Map<String, Object> result = new LinkedHashMap<>();
			if (!values.isEmpty() && values.get(0).isJsonPrimitive() && values.get(0).getAsJsonPrimitive().isNumber())
			{
				double elevation = values.get(0).getAsDouble();
				if (!Double.isNaN(elevation))
					result.put("elevation", Math.round(elevation * 10) / 10.0);
			}
			CACHE.put(key, result);
			return Response.ok(result).build();
		}
		catch (InterruptedException e)
		{
			Thread.currentThread().interrupt();
			return Response.status(Response.Status.BAD_GATEWAY).entity(Map.of("error", "UNAVAILABLE")).build();
		}
		catch (Exception e)
		{
			CousinExternalService.switchOffIfGone(e, "Open-Meteo Elevation", ServerProperty.OPEN_METEO_ELEVATION_ENABLED, ServerProperty.OPEN_METEO_ELEVATION_FAILURE);
			return Response.status(Response.Status.BAD_GATEWAY).entity(Map.of("error", "UNAVAILABLE")).build();
		}
	}
}
