package jhi.germinate.server.util;

import jakarta.mail.*;
import jakarta.mail.internet.*;
import jhi.germinate.resource.ViewUserDetailsType;
import jhi.germinate.resource.enums.*;
import jhi.germinate.server.GatekeeperClient;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.logging.*;
import java.util.stream.Collectors;

/**
 * COUSIN: e-mails of Germinate itself, through the mail server of config.properties (email.server, email.port,
 * email.username, email.password, email.address as the sender, email.use.tls.1.2; the same as the feedback). Not
 * configured: nothing is sent (logged). Sent in the background, one message per recipient (no one sees the others).
 */
public class CousinMail
{
	/** The administrators with an e-mail address, without the accounts that are not people (CousinSystemAccounts) */
	public static List<String> administratorAddresses()
	{
		return CousinSystemAccounts.withoutSystemAccounts(GatekeeperClient.getUsers()).stream()
								   .filter(u -> u.getUserType() == UserType.ADMIN)
								   .map(ViewUserDetailsType::getEmailAddress)
								   .filter(a -> !StringUtils.isEmpty(a) && a.contains("@"))
								   .map(String::trim)
								   .distinct()
								   .collect(Collectors.toList());
	}

	/** A plain text message to each address, in the background */
	public static void sendInBackground(List<String> addresses, String subject, String text)
	{
		if (addresses == null || addresses.isEmpty())
		{
			Logger.getLogger("").log(Level.WARNING, "COUSIN: no recipient for the e-mail \"" + subject + "\"");
			return;
		}
		if (!PropertyWatcher.isEmailConfigured())
		{
			Logger.getLogger("").log(Level.WARNING, "COUSIN: the e-mail \"" + subject + "\" was not sent: no mail server in config.properties (email.*)");
			return;
		}
		Thread thread = new Thread(() -> send(addresses, subject, text), "cousin-mail");
		thread.setDaemon(true);
		thread.start();
	}

	private static void send(List<String> addresses, String subject, String text)
	{
		String username = PropertyWatcher.get(ServerProperty.EMAIL_USERNAME);
		String password = PropertyWatcher.get(ServerProperty.EMAIL_PASSWORD);
		String port = PropertyWatcher.get(ServerProperty.EMAIL_PORT);

		Properties props = new Properties();
		props.put("mail.smtp.host", PropertyWatcher.get(ServerProperty.EMAIL_SERVER));
		props.put("mail.smtp.port", StringUtils.isEmpty(port) ? "25" : port.trim());
		props.put("mail.smtp.auth", Boolean.toString(!StringUtils.isEmpty(password)));
		props.put("mail.smtp.starttls.enable", "true");
		props.put("mail.smtp.connectiontimeout", "15000");
		props.put("mail.smtp.timeout", "15000");
		if (PropertyWatcher.getBoolean(ServerProperty.EMAIL_USE_TLS_1_2))
			props.put("mail.smtp.ssl.protocols", "TLSv1.2");

		Session session = Session.getInstance(props, StringUtils.isEmpty(password) ? null : new Authenticator()
		{
			@Override
			protected PasswordAuthentication getPasswordAuthentication()
			{
				return new PasswordAuthentication(username, password);
			}
		});

		for (String address : addresses)
		{
			try
			{
				MimeMessage message = new MimeMessage(session);
				message.setFrom(new InternetAddress(PropertyWatcher.get(ServerProperty.EMAIL_ADDRESS)));
				message.setRecipients(Message.RecipientType.TO, InternetAddress.parse(address));
				message.setSubject(subject, StandardCharsets.UTF_8.name());
				message.setText(text, StandardCharsets.UTF_8.name());
				message.setSentDate(new Date());
				Transport.send(message);
			}
			catch (Exception e)
			{
				Logger.getLogger("").log(Level.WARNING, "COUSIN: the e-mail \"" + subject + "\" could not be sent to an administrator: " + e.getMessage());
			}
		}
	}
}
