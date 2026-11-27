package jhi.germinate.server.resource.comment;

import jhi.germinate.resource.ViewUserDetailsType;
import jhi.germinate.server.database.codegen.tables.pojos.ViewTableComments;
import lombok.*;
import lombok.experimental.Accessors;

/**
 * COUSIN: a comment with more about its author, from Gatekeeper: their institution (name and acronym) and their type of
 * user in this Germinate (ADMIN, DATA_CURATOR, AUTH_USER; null when not known). Shown with the comments of a germplasm.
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

	public CommentWithUser(ViewTableComments comment, ViewUserDetailsType user)
	{
		super(comment);
		if (user != null)
		{
			setUserName(user.getFullName());
			this.userInstitution = user.getName();
			this.userInstitutionAcronym = user.getAcronym();
			this.userType = user.getUserType() == null ? null : user.getUserType().name();
		}
	}
}
