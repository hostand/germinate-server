package jhi.germinate.server.util;

import jhi.germinate.resource.enums.ServerProperty;

import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.time.*;
import java.util.*;

/**
 * COUSIN: the public services of the map points (Nominatim, Open-Meteo Elevation). A service that is gone (its address
 * unknown, not found, refused, or an answer in another format: it moved or changed) is switched off, and the reason
 * kept for the Plugins page ("date|kind|detail"; kind: HTTP, HOST, FORMAT). Passing troubles (a timeout, too many
 * requests, a server error) leave it on. Switched on again by an administrator: the reason goes. When it switches
 * itself off, the administrators (with an e-mail address, not the system accounts) are told by e-mail.
 */
public class CousinExternalService
{
	public static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NORMAL).build();

	/** An answer of the service that is not passing: it is switched off */
	public static class GoneException extends Exception
	{
		final String kind;
		final String detail;

		public GoneException(String kind, String detail)
		{
			super(kind + " " + detail);
			this.kind = kind;
			this.detail = detail;
		}
	}

	/** The status of an answer: 200 fine, a GoneException when the service is gone, a PassingException otherwise */
	public static void checkStatus(int status) throws GoneException, PassingException
	{
		if (status == 200)
			return;
		if (status == 404 || status == 410 || status == 401 || status == 403 || status == 405 || status == 301 || status == 302 || status == 308)
			throw new GoneException("HTTP", Integer.toString(status));
		throw new PassingException();
	}

	/** A trouble that passes (the service on) */
	public static class PassingException extends Exception
	{
	}

	/** The service gone (unknown host or a GoneException): switched off with its reason, the administrators told; true when it was */
	public static synchronized boolean switchOffIfGone(Exception e, String name, ServerProperty enabled, ServerProperty failure)
	{
		String kind = null;
		String detail = "";
		if (e instanceof GoneException)
		{
			kind = ((GoneException) e).kind;
			detail = ((GoneException) e).detail;
		}
		else if (hasCause(e, UnknownHostException.class))
		{
			kind = "HOST";
		}
		// Not gone, or already switched off (by another request at the same time)
		if (kind == null || !PropertyWatcher.getBoolean(enabled))
			return false;
		LocalDate today = LocalDate.now();
		PropertyWatcher.setBoolean(enabled, false);
		PropertyWatcher.set(failure, today + "|" + kind + "|" + detail);

		String reason = switch (kind)
		{
			case "HTTP" -> "the service answered with an error (HTTP " + detail + "); its address may have changed";
			case "HOST" -> "the address of the service no longer exists";
			default -> "the service answered in an unexpected format";
		};
		CousinMail.sendInBackground(CousinMail.administratorAddresses(),
			"[Germinate] " + name + " was switched off automatically",
			"Hello,\n\n"
				+ "The " + name + " plugin of Germinate was switched off automatically on " + today + ": " + reason + ".\n\n"
				+ "While it is off, Germinate does not use it. Once the service works again (or its address has been checked), "
				+ "an administrator can switch it on again in Settings > Advanced settings > Plugins.\n\n"
				+ "This message was sent to the administrators of Germinate.\n");
		return true;
	}

	/** Saved by an administrator: on, the reason of the last switch off goes; off, it stays */
	public static void saved(ServerProperty enabled, ServerProperty failure, Boolean on)
	{
		boolean value = Boolean.TRUE.equals(on);
		PropertyWatcher.setBoolean(enabled, value);
		if (value)
			PropertyWatcher.set(failure, null);
	}

	/** The reason of the last switch off, null when none (or the service on) */
	public static String failure(ServerProperty enabled, ServerProperty failure)
	{
		if (PropertyWatcher.getBoolean(enabled))
			return null;
		String value = PropertyWatcher.get(failure);
		return value == null || value.isBlank() ? null : value;
	}

	private static boolean hasCause(Throwable e, Class<? extends Throwable> type)
	{
		Set<Throwable> seen = new HashSet<>();
		for (Throwable t = e; t != null && seen.add(t); t = t.getCause())
		{
			if (type.isInstance(t))
				return true;
		}
		return false;
	}
}
