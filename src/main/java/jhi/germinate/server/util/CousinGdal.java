package jhi.germinate.server.util;

import com.google.gson.*;
import jhi.germinate.resource.enums.ServerProperty;
import org.jooq.tools.StringUtils;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.Files;
import java.time.Duration;
import java.util.*;

/**
 * COUSIN: the GDAL integration (Settings > Advanced > Integrations): the GeoTIFF upload is offered only with it on.
 * <p>
 * GDAL runs in a service of its own (not in the Germinate container), reached by HTTP with the token set on both sides.
 */
public class CousinGdal
{
	// The host may be a plain container name (no dot)
	private static final String URL_PATTERN = "(?i)^https?://[^\\s/?#]+(/[^\\s?#]*)?$";

	/**
	 * Whether the integration is switched on with its address and token
	 */
	public static boolean isEnabled()
	{
		return PropertyWatcher.getBoolean(ServerProperty.GDAL_ENABLED)
				&& !StringUtils.isBlank(PropertyWatcher.get(ServerProperty.GDAL_URL))
				&& !StringUtils.isBlank(PropertyWatcher.get(ServerProperty.GDAL_TOKEN));
	}

	/**
	 * The largest GeoTIFF taken, in GB; null: no limit
	 */
	public static Double maxFileSize()
	{
		String value = PropertyWatcher.get(ServerProperty.GDAL_MAX_FILE_SIZE);
		Double size = StringUtils.isBlank(value) ? null : PropertyWatcher.getDouble(ServerProperty.GDAL_MAX_FILE_SIZE);
		return size != null && size > 0 ? size : null;
	}

	/** Whether a file of this size (bytes) is over the limit */
	public static boolean isTooLarge(long bytes)
	{
		Double max = maxFileSize();
		return max != null && bytes > max * 1024 * 1024 * 1024;
	}

	/**
	 * The address without spaces around and slashes at the end, null when empty
	 */
	public static String cleanUrl(String url)
	{
		return StringUtils.isBlank(url) ? null : url.trim().replaceAll("/+$", "");
	}

	public static String cleanToken(String token)
	{
		return StringUtils.isBlank(token) ? null : token.trim();
	}

	/**
	 * The test of the connection: the version of GDAL asked to the service. The outcome: success with version, else the
	 * status of the answer and a reason (invalidUrl, unauthorized, notFound, unreachable, error).
	 */
	public static Map<String, Object> test(String url, String token)
	{
		Map<String, Object> result = new HashMap<>();
		result.put("success", false);

		url = cleanUrl(url);
		token = cleanToken(token);

		if (url == null || token == null || !url.matches(URL_PATTERN))
		{
			result.put("reason", "invalidUrl");
			return result;
		}

		try
		{
			HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(10)).build();
			HttpRequest request = HttpRequest.newBuilder(URI.create(url + "/version"))
											 .timeout(Duration.ofSeconds(20))
											 .header("Authorization", "Bearer " + token)
											 .header("Accept", "application/json")
											 .GET()
											 .build();
			HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
			int status = response.statusCode();
			String version = status == 200 ? version(response.body()) : null;
			result.put("status", status);

			if (version != null)
			{
				result.put("success", true);
				result.put("version", version);
			}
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

		return result;
	}

	/** The outcome of a conversion: the corners of the image (south, west, north, east) or why there is none */
	public static class Conversion
	{
		public double[] bounds;
		// noCoordinates, unreadable, error
		public String   reason;
	}

	/**
	 * Converts a GeoTIFF to the image for the maps (PNG in web mercator) with the GDAL service
	 */
	public static Conversion convert(File tif, File png)
	{
		Conversion result = new Conversion();
		result.reason = "error";
		try
		{
			HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(10)).build();
			HttpRequest request = HttpRequest.newBuilder(URI.create(cleanUrl(PropertyWatcher.get(ServerProperty.GDAL_URL)) + "/convert"))
											 // Large files take minutes
											 .timeout(Duration.ofHours(2))
											 .header("Authorization", "Bearer " + cleanToken(PropertyWatcher.get(ServerProperty.GDAL_TOKEN)))
											 .header("Content-Type", "image/tiff")
											 .POST(HttpRequest.BodyPublishers.ofFile(tif.toPath()))
											 .build();
			HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
			try (InputStream body = response.body())
			{
				if (response.statusCode() == 200)
				{
					double[] bounds = Arrays.stream(response.headers().firstValue("X-Bounds").orElse("").split(",")).mapToDouble(Double::parseDouble).toArray();
					if (bounds.length != 4)
						return result;
					Files.copy(body, png.toPath());
					result.bounds = bounds;
					result.reason = null;
				}
				else if (response.statusCode() == 422)
				{
					String reason = JsonParser.parseReader(new InputStreamReader(body)).getAsJsonObject().get("error").getAsString();
					result.reason = "noCoordinates".equals(reason) ? reason : "unreadable";
				}
			}
		}
		catch (InterruptedException e)
		{
			Thread.currentThread().interrupt();
		}
		catch (Exception e)
		{
			e.printStackTrace();
		}
		return result;
	}

	/** The version of GDAL in the answer, null when it isn't the answer of a GDAL service */
	private static String version(String body)
	{
		try
		{
			return JsonParser.parseString(body).getAsJsonObject().get("gdalVersion").getAsString();
		}
		catch (Exception e)
		{
			return null;
		}
	}
}
