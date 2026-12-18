package jhi.germinate.server.resource.datasets;

import jakarta.ws.rs.*;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.*;
import jhi.germinate.resource.enums.UserType;
import jhi.germinate.server.*;
import jhi.germinate.server.database.codegen.tables.records.*;
import jhi.germinate.server.resource.ContextResource;
import jhi.germinate.server.util.*;
import org.jooq.*;
import org.jooq.impl.DSL;

import java.io.IOException;
import java.sql.*;
import java.util.*;

import static jhi.germinate.server.database.codegen.tables.Collaborators.COLLABORATORS;
import static jhi.germinate.server.database.codegen.tables.Datasetcollaborators.DATASETCOLLABORATORS;
import static jhi.germinate.server.database.codegen.tables.Datasets.DATASETS;
import static jhi.germinate.server.database.codegen.tables.Projectcollaborators.PROJECTCOLLABORATORS;

/**
 * COUSIN: the collaborators of a dataset added, changed and removed by the users who can add to the dataset
 * (CousinDatasetUpload.editableBy: administrators; its creator; the users given a permission on it while private).
 * The original uploader (role Data Uploader or Data Submitter) can be neither changed nor removed. A collaborator who
 * is also in other datasets or projects is not changed there: this dataset gets a person of its own.
 */
@Path("dataset/{datasetId}/collaborator/item")
@Secured(UserType.DATA_CURATOR)
public class CousinDatasetCollaboratorResource extends ContextResource
{
	private static final List<String> LOCKED_ROLES = Arrays.asList("data uploader", "data submitter");
	/** Never roles of a collaborator: the account types of Germinate (no confusion with them) */
	private static final List<String> NOT_ALLOWED_ROLES = Arrays.asList("admin", "administrator", "user", "regular user");
	public static final String NOT_ALLOWED_MESSAGE = "Admin, Administrator, User and Regular User are account types, not roles.";

	@PathParam("datasetId")
	private Integer datasetId;

	/** Whether the user can add to the collaborators of the dataset */
	@GET
	@Path("/editable")
	@Produces(MediaType.APPLICATION_JSON)
	public boolean getEditable()
		throws SQLException
	{
		try (Connection conn = Database.getConnection())
		{
			return canEdit(Database.getContext(conn));
		}
	}

	@PUT
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public boolean putCollaborator(CousinDatasetUpload.Collaborator collaborator)
		throws SQLException, IOException
	{
		String problem = problem(collaborator);
		if (problem != null)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode(), problem);
			return false;
		}
		if (isLocked(collaborator.role))
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode(), "The role " + collaborator.role.trim() + " is given by the import only.");
			return false;
		}
		if (isNotAllowed(collaborator.role))
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode(), NOT_ALLOWED_MESSAGE);
			return false;
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			if (!canEdit(context))
			{
				resp.sendError(Response.Status.FORBIDDEN.getStatusCode());
				return false;
			}

			context.transaction(configuration -> {
				DSLContext tx = DSL.using(configuration);
				CousinDatasetUpload.collaborator(tx, datasetId, collaborator, new Timestamp(System.currentTimeMillis()), null);
			});
			return true;
		}
	}

	@PATCH
	@Path("/{collaboratorId:\\d+}")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public boolean patchCollaborator(@PathParam("collaboratorId") Integer collaboratorId, CousinDatasetUpload.Collaborator collaborator)
		throws SQLException, IOException
	{
		String problem = problem(collaborator);
		if (problem != null)
		{
			resp.sendError(Response.Status.BAD_REQUEST.getStatusCode(), problem);
			return false;
		}

		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			if (!canEdit(context))
			{
				resp.sendError(Response.Status.FORBIDDEN.getStatusCode());
				return false;
			}

			List<DatasetcollaboratorsRecord> links = links(context, collaboratorId);
			if (links.isEmpty())
			{
				resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
				return false;
			}
			// The original uploader: changed by an administrator only, and its role always kept
			if (links.stream().anyMatch(l -> isLocked(l.getCollaboratorRoles())))
			{
				AuthenticationFilter.UserDetails userDetails = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();
				if (!userDetails.isAtLeast(UserType.ADMIN))
				{
					resp.sendError(Response.Status.FORBIDDEN.getStatusCode(), "The original uploader can only be changed by an administrator.");
					return false;
				}
				collaborator.role = links.stream().map(DatasetcollaboratorsRecord::getCollaboratorRoles).distinct().collect(java.util.stream.Collectors.joining("; "));
			}
			else if (isLocked(collaborator.role))
			{
				resp.sendError(Response.Status.FORBIDDEN.getStatusCode(), "This role is given by the upload only.");
				return false;
			}
			else if (isNotAllowed(collaborator.role))
			{
				resp.sendError(Response.Status.BAD_REQUEST.getStatusCode(), NOT_ALLOWED_MESSAGE);
				return false;
			}

			context.transaction(configuration -> {
				DSLContext tx = DSL.using(configuration);
				Timestamp now = new Timestamp(System.currentTimeMillis());
				Integer institutionId = CousinDatasetUpload.institution(tx, collaborator, now, null);

				// Also in other datasets or projects: a person of its own for this dataset; else the person changed
				boolean shared = tx.fetchExists(DATASETCOLLABORATORS, DATASETCOLLABORATORS.COLLABORATOR_ID.eq(collaboratorId).and(DATASETCOLLABORATORS.DATASET_ID.ne(datasetId)))
					|| tx.fetchExists(PROJECTCOLLABORATORS, PROJECTCOLLABORATORS.COLLABORATOR_ID.eq(collaboratorId));
				Integer personId = collaboratorId;
				if (shared)
				{
					CollaboratorsRecord person = tx.newRecord(COLLABORATORS);
					fill(person, collaborator, institutionId);
					person.setCreatedOn(now);
					person.store();
					personId = person.getId();
				}
				else
				{
					CollaboratorsRecord person = tx.selectFrom(COLLABORATORS).where(COLLABORATORS.ID.eq(collaboratorId)).fetchAny();
					fill(person, collaborator, institutionId);
					person.store();
				}

				tx.deleteFrom(DATASETCOLLABORATORS).where(DATASETCOLLABORATORS.DATASET_ID.eq(datasetId)).and(DATASETCOLLABORATORS.COLLABORATOR_ID.eq(collaboratorId)).execute();
				CousinDatasetUpload.linkRole(tx, datasetId, personId, collaborator.role.trim(), now);
			});
			return true;
		}
	}

	@DELETE
	@Path("/{collaboratorId:\\d+}")
	@Produces(MediaType.APPLICATION_JSON)
	public boolean deleteCollaborator(@PathParam("collaboratorId") Integer collaboratorId)
		throws SQLException, IOException
	{
		try (Connection conn = Database.getConnection())
		{
			DSLContext context = Database.getContext(conn);
			if (!canEdit(context))
			{
				resp.sendError(Response.Status.FORBIDDEN.getStatusCode());
				return false;
			}

			List<DatasetcollaboratorsRecord> links = links(context, collaboratorId);
			if (links.isEmpty())
			{
				resp.sendError(Response.Status.NOT_FOUND.getStatusCode());
				return false;
			}
			if (links.stream().anyMatch(l -> isLocked(l.getCollaboratorRoles())))
			{
				resp.sendError(Response.Status.FORBIDDEN.getStatusCode(), "The original uploader cannot be removed.");
				return false;
			}

			context.transaction(configuration -> {
				DSLContext tx = DSL.using(configuration);
				tx.deleteFrom(DATASETCOLLABORATORS).where(DATASETCOLLABORATORS.DATASET_ID.eq(datasetId)).and(DATASETCOLLABORATORS.COLLABORATOR_ID.eq(collaboratorId)).execute();
				// The person in nothing else any more: removed
				boolean used = tx.fetchExists(DATASETCOLLABORATORS, DATASETCOLLABORATORS.COLLABORATOR_ID.eq(collaboratorId))
					|| tx.fetchExists(PROJECTCOLLABORATORS, PROJECTCOLLABORATORS.COLLABORATOR_ID.eq(collaboratorId));
				if (!used)
					tx.deleteFrom(COLLABORATORS).where(COLLABORATORS.ID.eq(collaboratorId)).execute();
			});
			return true;
		}
	}

	private boolean canEdit(DSLContext context)
	{
		AuthenticationFilter.UserDetails userDetails = (AuthenticationFilter.UserDetails) securityContext.getUserPrincipal();
		boolean admin = userDetails.isAtLeast(UserType.ADMIN);
		return datasetId != null && context.fetchExists(DATASETS, DATASETS.ID.eq(datasetId).and(CousinDatasetUpload.editableBy(userDetails.getId(), admin)));
	}

	private List<DatasetcollaboratorsRecord> links(DSLContext context, Integer collaboratorId)
	{
		return context.selectFrom(DATASETCOLLABORATORS)
					  .where(DATASETCOLLABORATORS.DATASET_ID.eq(datasetId))
					  .and(DATASETCOLLABORATORS.COLLABORATOR_ID.eq(collaboratorId))
					  .fetch();
	}

	/** The roles of a collaborator (separated by ";") contain an account type (Admin, Administrator, User, Regular User) */
	public static boolean isNotAllowed(String roles)
	{
		if (StringUtils.isEmpty(roles))
			return false;
		return Arrays.stream(roles.split(";")).map(r -> r.trim().toLowerCase(Locale.ROOT)).anyMatch(NOT_ALLOWED_ROLES::contains);
	}

	/** The roles of a collaborator (separated by ";") contain one of the original uploader */
	public static boolean isLocked(String roles)
	{
		if (StringUtils.isEmpty(roles))
			return false;
		return Arrays.stream(roles.split(";")).map(r -> r.trim().toLowerCase(Locale.ROOT)).anyMatch(LOCKED_ROLES::contains);
	}

	private static String problem(CousinDatasetUpload.Collaborator c)
	{
		if (c == null || StringUtils.isEmpty(c.firstName) || StringUtils.isEmpty(c.lastName))
			return "First and last name are required.";
		if (StringUtils.isEmpty(c.role))
			return "The role is required.";
		return null;
	}

	private static void fill(CollaboratorsRecord person, CousinDatasetUpload.Collaborator c, Integer institutionId)
	{
		person.setFirstName(c.firstName.trim());
		person.setLastName(c.lastName.trim());
		person.setEmail(StringUtils.isEmpty(c.email) ? null : c.email.trim());
		person.setPhone(StringUtils.isEmpty(c.phone) ? null : c.phone.trim());
		person.setExternalId(StringUtils.isEmpty(c.externalId) ? null : c.externalId.trim());
		person.setInstitutionId(institutionId);
	}
}
