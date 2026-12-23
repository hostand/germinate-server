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
 * COUSIN: the place of a point of a map (Pick on map of a template location, the new location of a germplasm), from the
 * public Nominatim of OpenStreetMap (Settings > Advanced > Plugins, nominatim.enabled). Its usage policy: at most one
 * request a second for the whole application, an own User-Agent, the answers kept (here: the last 1000 points, to 5
 * decimals, about 1 m). GET location/reverse-geocode?latitude=&longitude= -> { name, countryCode, displayName } (name:
 * city, town, village... the most precise populated place found; nulls left out). 409 { error: DISABLED } when off,
 * 400 { error: COORDINATES_INVALID }, 502 { error: UNAVAILABLE } when Nominatim does not answer (gone: switched off, see
 * CousinExternalService).
 */
@Path("location/reverse-geocode")
@Secured(UserType.DATA_CURATOR)
public class CousinReverseGeocodeResource
{
	private static final String   URL        = "https://nominatim.openstreetmap.org/reverse";
	private static final String   USER_AGENT = "Germinate-COUSIN/4.9 (reverse geocoding of map points)";
	private static final long     SPACING_MS = 1100;
	private static final int      CACHE_SIZE = 1000;
	/** The place, the most precise first */
	private static final String[] PLACE      = {"city", "town", "village", "hamlet", "municipality", "suburb", "county", "state_district", "state"};

	private static final Map<String, Map<String, Object>> CACHE = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true)
	{
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Map<String, Object>> eldest)
		{
			return size() > CACHE_SIZE;
		}
	});
	private static final Object LOCK = new Object();
	private static long lastCall = 0;

	@GET
	@Produces(MediaType.APPLICATION_JSON)
	public Response get(@QueryParam("latitude") Double latitude, @QueryParam("longitude") Double longitude)
	{
		if (!PropertyWatcher.getBoolean(ServerProperty.NOMINATIM_ENABLED))
			return Response.status(Response.Status.CONFLICT).entity(Map.of("error", "DISABLED")).build();
		if (latitude == null || longitude == null || Math.abs(latitude) > 90 || Math.abs(longitude) > 180)
			return Response.status(Response.Status.BAD_REQUEST).entity(Map.of("error", "COORDINATES_INVALID")).build();

		String key = String.format(Locale.ROOT, "%.5f,%.5f", latitude, longitude);
		Map<String, Object> cached = CACHE.get(key);
		if (cached != null)
			return Response.ok(cached).build();

		try
		{
			String body;
			// One request a second for the whole application
			synchronized (LOCK)
			{
				long wait = lastCall + SPACING_MS - System.currentTimeMillis();
				if (wait > 0)
					Thread.sleep(wait);
				HttpRequest request = HttpRequest.newBuilder(URI.create(String.format(Locale.ROOT, "%s?format=jsonv2&addressdetails=1&zoom=14&lat=%.6f&lon=%.6f", URL, latitude, longitude)))
												 .timeout(Duration.ofSeconds(10))
												 .header("User-Agent", USER_AGENT)
												 .header("Accept-Language", "en")
												 .GET()
												 .build();
				HttpResponse<String> response = CousinExternalService.CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
				lastCall = System.currentTimeMillis();
				CousinExternalService.checkStatus(response.statusCode());
				body = response.body();
			}

			// An object (with { error } where there is no place, at sea): anything else, the service changed
			JsonElement parsed;
			try
			{
				parsed = JsonParser.parseString(body);
			}
			catch (JsonParseException e)
			{
				throw new CousinExternalService.GoneException("FORMAT", "");
			}
			if (!parsed.isJsonObject())
				throw new CousinExternalService.GoneException("FORMAT", "");
			JsonObject json = parsed.getAsJsonObject();
			Map<String, Object> result = new LinkedHashMap<>();
			JsonObject address = json.has("address") && json.get("address").isJsonObject() ? json.getAsJsonObject("address") : new JsonObject();
			for (String field : PLACE)
			{
				if (address.has(field) && !address.get(field).getAsString().isBlank())
				{
					result.put("name", address.get(field).getAsString());
					break;
				}
			}
			if (address.has("country_code"))
				result.put("countryCode", address.get("country_code").getAsString().toUpperCase(Locale.ROOT));
			if (json.has("display_name"))
				result.put("displayName", json.get("display_name").getAsString());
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
			CousinExternalService.switchOffIfGone(e, "Nominatim", ServerProperty.NOMINATIM_ENABLED, ServerProperty.NOMINATIM_FAILURE);
			return Response.status(Response.Status.BAD_GATEWAY).entity(Map.of("error", "UNAVAILABLE")).build();
		}
	}
}
