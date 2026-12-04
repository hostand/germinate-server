package jhi.germinate.server.resource.comment;

import jhi.germinate.resource.ViewUserDetailsType;
import jhi.germinate.resource.enums.ServerProperty;
import jhi.germinate.server.util.PropertyWatcher;
import jhi.germinate.server.database.codegen.tables.pojos.ViewTableComments;
import lombok.*;
import lombok.experimental.Accessors;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Locale;

/**
 * COUSIN: a comment with more about its author, from Gatekeeper: their institution (name and acronym), their type of
 * user in this Germinate (ADMIN, DATA_CURATOR, AUTH_USER; null when not known) and the SHA-256 hash of their email (trimmed,
 * in lower case: the key of their Gravatar; the email itself is never sent). Shown with the comments of a germplasm.
 */
@Getter
@Setter
@NoArgsConstructor
@Accessors(chain = true)
public class CommentWithUser extends ViewTableComments
{
	private String userInstitution;
	private String userInstitutionAcronym;
	private String userType;
	private String userEmailHash;

	public CommentWithUser(ViewTableComments comment, ViewUserDetailsType user)
	{
		super(comment);
		if (user != null)
		{
			setUserName(user.getFullName());
			this.userInstitution = user.getName();
			this.userInstitutionAcronym = user.getAcronym();
			this.userType = user.getUserType() == null ? null : user.getUserType().name();
			// Only with Gravatar enabled in the settings: otherwise nothing about the email is sent
			if (PropertyWatcher.getBoolean(ServerProperty.GRAVATAR_ENABLED))
				this.userEmailHash = sha256(user.getEmailAddress());
		}
	}

	// The hash of an email as Gravatar expects it (hexadecimal, lower case); null without an email
	private static String sha256(String email)
	{
		if (email == null || email.trim().isEmpty())
			return null;

		try
		{
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(email.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
			StringBuilder builder = new StringBuilder();
			for (byte b : digest)
				builder.append(String.format("%02x", b));
			return builder.toString();
		}
		catch (NoSuchAlgorithmException e)
		{
			return null;
		}
	}
}
